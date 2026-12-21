package com.fongmi.android.tv.ui.custom;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.text.Editable;
import android.text.TextWatcher;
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
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdDiagnosticsTextBindingTest.DiagnosticsSourceShadow.class,
        PlayerOsdDiagnosticsTextBindingTest.PlayerShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlayerOsdDiagnosticsTextBindingTest {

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
    public void fiveEqualBindsNotifyOncePerColumnButStillReadEverySnapshot() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind();
        fixture.assertMain("State: playing");
        fixture.assertExtra("Device: TV", View.VISIBLE);
        System.out.println("c32-text-notifications binds=5 main=" + fixture.mainWatcher.changes + " extra=" + fixture.extraWatcher.changes);
        assertEquals(1, fixture.mainWatcher.changes);
        assertEquals(1, fixture.extraWatcher.changes);
        assertEquals(5, fixture.content.reads);
    }

    @Test
    public void columnChangesAreAppliedIndependently() {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.content.main = "State: paused";
        fixture.bind();
        fixture.assertMain("State: paused");
        assertEquals(2, fixture.mainWatcher.changes);
        assertEquals(1, fixture.extraWatcher.changes);
        fixture.content.extra = "Device: other TV";
        fixture.bind();
        fixture.assertExtra("Device: other TV", View.VISIBLE);
        assertEquals(2, fixture.mainWatcher.changes);
        assertEquals(2, fixture.extraWatcher.changes);
    }

    @Test
    public void portraitCombinesBothColumnsAndLandscapeRestoresIndependentViews() {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.resize(600, 1000);
        fixture.bind();
        fixture.assertMain("State: playing\nDevice: TV");
        fixture.assertExtra("Device: TV", View.GONE);
        assertEquals(2, fixture.mainWatcher.changes);
        assertEquals(1, fixture.extraWatcher.changes);
        fixture.content.extra = "Device: other TV";
        fixture.bind();
        fixture.assertMain("State: playing\nDevice: other TV");
        fixture.resize(1000, 600);
        fixture.bind();
        fixture.assertMain("State: playing");
        fixture.assertExtra("Device: other TV", View.VISIBLE);
        assertEquals(4, fixture.mainWatcher.changes);
        assertEquals(2, fixture.extraWatcher.changes);
    }

    @Test
    public void externalTextChangesAreRestoredAndEqualCharactersAreNotRebound() {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.main.setText("External main");
        fixture.extra.setText("External extra");
        fixture.resetWatchers();
        fixture.bind();
        fixture.assertMain("State: playing");
        fixture.assertExtra("Device: TV", View.VISIBLE);
        assertEquals(1, fixture.mainWatcher.changes);
        assertEquals(1, fixture.extraWatcher.changes);
        fixture.main.setText(new StringBuilder("State: playing"));
        fixture.extra.setText(new StringBuilder("Device: TV"));
        fixture.resetWatchers();
        fixture.bind();
        assertEquals(0, fixture.mainWatcher.changes);
        assertEquals(0, fixture.extraWatcher.changes);
    }

    @Test
    public void emptyTextHidesPanelAndReappearsWhenFreshContentArrives() {
        Fixture fixture = new Fixture();
        fixture.content.main = "";
        fixture.content.extra = "";
        for (int i = 0; i < 5; i++) fixture.bind();
        fixture.assertMain("");
        fixture.assertExtra("", View.GONE);
        assertEquals(View.GONE, fixture.panel.getVisibility());
        assertEquals(0, fixture.mainWatcher.changes);
        assertEquals(0, fixture.extraWatcher.changes);
        fixture.content.main = "State: ready";
        fixture.bind();
        fixture.assertMain("State: ready");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        fixture.content.main = "";
        fixture.bind();
        assertEquals(View.GONE, fixture.panel.getVisibility());
        assertEquals(2, fixture.mainWatcher.changes);
    }

    @Test
    public void hiddenAndMissingPlayerPathsKeepVisibilityAndRefreshOnReturn() {
        Fixture fixture = new Fixture();
        fixture.bind();
        PlayerSetting.putOsdDiagnostics(false);
        fixture.content.main = "State: paused";
        fixture.bind();
        assertEquals(View.GONE, fixture.panel.getVisibility());
        fixture.assertMain("State: playing");
        PlayerSetting.putOsdDiagnostics(true);
        fixture.bind();
        fixture.assertMain("State: paused");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", true);
        fixture.bind();
        assertEquals(View.GONE, fixture.panel.getVisibility());
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        fixture.bind();
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        fixture.bindWithPlayer(null);
        assertEquals(View.GONE, fixture.panel.getVisibility());
        fixture.content.main = "State: ready";
        fixture.bind();
        fixture.assertMain("State: ready");
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", false);
        fixture.bind();
        assertEquals(View.GONE, fixture.panel.getVisibility());
    }

    @Test
    public void sameScenarioLayoutCanBeCapturedForVisualReview() throws IOException {
        Fixture fixture = new Fixture();
        fixture.content.main = "Playback diagnostics\nVideo: 1920 x 1080\nPosition: 01:23 / 42:00";
        fixture.content.extra = "Audio: stereo\nNetwork: 2.0 MB/s\nFrames: 0 dropped";
        fixture.resize(1280, 720);
        fixture.bind();
        fixture.resize(1280, 720);
        assertTrue(fixture.main.getWidth() > 0);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        String directory = System.getenv("WEBHTV_TVPERF_EVIDENCE_DIR");
        if (directory == null || directory.isEmpty()) return;
        File folder = new File(directory);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create capture directory");
        Bitmap bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xFF101010);
        fixture.root.draw(new Canvas(bitmap));
        try (FileOutputStream output = new FileOutputStream(new File(folder, "c32-current.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final View root;
        final View panel;
        final TextView main;
        final TextView extra;
        final PlayerOsdController controller;
        final DiagnosticsSourceShadow content;
        final CountingWatcher mainWatcher = new CountingWatcher();
        final CountingWatcher extraWatcher = new CountingWatcher();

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
            resize(1000, 600);
            main.addTextChangedListener(mainWatcher);
            extra.addTextChangedListener(extraWatcher);
        }

        void bind() { bindWithPlayer(player); }

        void bindWithPlayer(PlayerManager player) {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void resize(int width, int height) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
        }

        void resetWatchers() {
            mainWatcher.changes = 0;
            extraWatcher.changes = 0;
        }

        void assertMain(String text) { assertEquals(text, main.getText().toString()); }

        void assertExtra(String text, int visibility) {
            assertEquals(text, extra.getText().toString());
            assertEquals(visibility, extra.getVisibility());
        }
    }

    private static final class CountingWatcher implements TextWatcher {
        int changes;

        @Override
        public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence text, int start, int before, int count) { changes++; }

        @Override
        public void afterTextChanged(Editable text) {}
    }

    @Implements(PlayerOsdController.class)
    public static class DiagnosticsSourceShadow {
        String main = "State: playing";
        String extra = "Device: TV";
        int reads;

        @Implementation
        protected Object getDiagnostics(PlayerManager player) {
            reads++;
            try {
                Class<?> type = Class.forName(PlayerOsdController.class.getName() + "$DiagnosticsText");
                Constructor<?> constructor = type.getDeclaredConstructor(String.class, String.class);
                constructor.setAccessible(true);
                return constructor.newInstance(main, extra);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }

        @Implementation
        protected void startDiagnosticsSampling(PlayerManager player) {}

        @Implementation
        protected void stopDiagnosticsSampling() {}
    }

    @Implements(PlayerManager.class)
    public static class PlayerShadow {
        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) {}
    }
}
