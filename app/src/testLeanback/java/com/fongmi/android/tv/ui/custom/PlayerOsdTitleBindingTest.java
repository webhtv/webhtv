package com.fongmi.android.tv.ui.custom;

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
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = PlayerOsdTitleBindingTest.SizePlayerShadow.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdTitleBindingTest {

    private boolean originalTitle;
    private boolean originalResolution;

    @Before
    public void enableTitleAndResolution() {
        originalTitle = PlayerSetting.isOsdTitle();
        originalResolution = PlayerSetting.isOsdResolution();
        PlayerSetting.putOsdTitle(true);
        PlayerSetting.putOsdResolution(true);
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putOsdTitle(originalTitle);
        PlayerSetting.putOsdResolution(originalResolution);
    }

    @Test
    public void regularEqualBindsNotifyOnlyOnceButStillReadCurrentValues() {
        assertEqualBinds("setTopLeft");
    }

    @Test
    public void controlsEqualBindsNotifyOnlyOnceButStillReadCurrentValues() {
        assertEqualBinds("setTopLeftForControls");
    }

    private void assertEqualBinds(String entrypoint) {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(entrypoint);
        fixture.assertText("First title\n1920 x 1080", View.VISIBLE);
        assertEquals("equal binds must not repeat real TextWatcher notifications", 1, fixture.watcher.changes);
        assertEquals(5, fixture.source.titleReads);
        assertEquals(5, fixture.size.reads);
    }

    @Test
    public void titleAndResolutionChangesAreAppliedByBothEntrypoints() {
        for (String entrypoint : entrypoints()) {
            Fixture fixture = new Fixture();
            fixture.bind(entrypoint);
            fixture.source.title = "Second title";
            fixture.bind(entrypoint);
            fixture.assertText("Second title\n1920 x 1080", View.VISIBLE);
            assertEquals(2, fixture.watcher.changes);
            fixture.size.text = "3840 x 2160";
            fixture.bind(entrypoint);
            fixture.assertText("Second title\n3840 x 2160", View.VISIBLE);
            assertEquals(3, fixture.watcher.changes);
            fixture.bind(entrypoint);
            assertEquals(3, fixture.watcher.changes);
            assertEquals(4, fixture.source.titleReads);
            assertEquals(4, fixture.size.reads);
        }
    }

    @Test
    public void actualViewTextRatherThanPreviousInputDeterminesRebinding() {
        for (String entrypoint : entrypoints()) {
            Fixture fixture = new Fixture();
            fixture.bind(entrypoint);
            fixture.topLeft.setText("External replacement");
            fixture.bind(entrypoint);
            fixture.assertText("First title\n1920 x 1080", View.VISIBLE);
            assertEquals(3, fixture.watcher.changes);
            fixture.topLeft.setText(new StringBuilder("First title\n1920 x 1080"));
            fixture.topLeft.setVisibility(View.GONE);
            fixture.bind(entrypoint);
            fixture.assertText("First title\n1920 x 1080", View.VISIBLE);
            assertEquals("equal actual characters must not be reassigned", 4, fixture.watcher.changes);
        }
    }

    @Test
    public void emptyNullAndAbsentPlayerKeepTextAndVisibilitySemantics() {
        for (String entrypoint : entrypoints()) {
            Fixture fixture = new Fixture();
            fixture.bind(entrypoint);
            fixture.source.title = null;
            fixture.bind(entrypoint);
            fixture.assertText("1920 x 1080", View.VISIBLE);
            fixture.bindWithoutPlayer(entrypoint);
            fixture.assertText("", View.GONE);
            int changes = fixture.watcher.changes;
            fixture.source.title = "";
            fixture.bindWithoutPlayer(entrypoint);
            fixture.assertText("", View.GONE);
            assertEquals(changes, fixture.watcher.changes);
            fixture.source.title = "Title only";
            fixture.bindWithoutPlayer(entrypoint);
            fixture.assertText("Title only", View.VISIBLE);
            fixture.source.title = null;
            fixture.size.text = "";
            fixture.bind(entrypoint);
            fixture.assertText("", View.GONE);
        }
    }

    @Test
    public void settingsAndControlsReentryRetainVisibilityAndForcedContent() {
        Fixture fixture = new Fixture();
        fixture.bind("setTopLeft");
        PlayerSetting.putOsdTitle(false);
        PlayerSetting.putOsdResolution(false);
        fixture.bind("setTopLeft");
        fixture.assertText("First title\n1920 x 1080", View.GONE);
        assertEquals(1, fixture.watcher.changes);
        fixture.bind("setTopLeftForControls");
        fixture.assertText("First title\n1920 x 1080", View.VISIBLE);
        assertEquals(1, fixture.watcher.changes);
        PlayerSetting.putOsdTitle(true);
        fixture.bind("setTopLeft");
        fixture.assertText("First title", View.VISIBLE);
        assertEquals(2, fixture.watcher.changes);
        fixture.bind("setTopLeftForControls");
        fixture.assertText("First title\n1920 x 1080", View.VISIBLE);
        assertEquals(3, fixture.watcher.changes);
        PlayerSetting.putOsdResolution(true);
        fixture.bind("setTopLeft");
        assertEquals(3, fixture.watcher.changes);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.bind("setTopLeft");
        fixture.assertText("First title\n1920 x 1080", View.GONE);
        assertEquals(3, fixture.watcher.changes);
        fixture.bind("setTopLeftForControls");
        fixture.assertText("First title\n1920 x 1080", View.VISIBLE);
        assertEquals(3, fixture.watcher.changes);
    }

    private static String[] entrypoints() {
        return new String[]{"setTopLeft", "setTopLeftForControls"};
    }

    private static final class Fixture {
        final MutableSource source = new MutableSource();
        final SizePlayerShadow size = Shadow.extract(source.player);
        final TextView topLeft;
        final PlayerOsdController controller;
        final CountingWatcher watcher = new CountingWatcher();

        Fixture() {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            topLeft = root.findViewById(R.id.osdTopLeft);
            controller = new PlayerOsdController(root, topLeft, root.findViewById(R.id.osdTopRight),
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight),
                    root.findViewById(R.id.osdDiagnostics), root.findViewById(R.id.osdMiniProgress), source, 14f);
            topLeft.addTextChangedListener(watcher);
        }

        void bind(String entrypoint) {
            ReflectionHelpers.callInstanceMethod(controller, entrypoint,
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, source.getPlayer()));
        }

        void bindWithoutPlayer(String entrypoint) {
            ReflectionHelpers.callInstanceMethod(controller, entrypoint,
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, null));
        }

        void assertText(String text, int visibility) {
            assertEquals(text, topLeft.getText().toString());
            assertEquals(visibility, topLeft.getVisibility());
        }
    }

    private static final class MutableSource implements PlayerOsdController.Source {
        final PlayerManager player = new PlayerManager(null);
        String title = "First title";
        int titleReads;

        @Override
        public PlayerManager getPlayer() {
            return player;
        }

        @Override
        public String getTitle() {
            titleReads++;
            return title;
        }
    }

    private static final class CountingWatcher implements TextWatcher {
        int changes;

        @Override
        public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence text, int start, int before, int count) {
            changes++;
        }

        @Override
        public void afterTextChanged(Editable text) {}
    }

    @Implements(PlayerManager.class)
    public static class SizePlayerShadow {
        String text = "1920 x 1080";
        int reads;

        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) {}

        @Implementation
        protected String getSizeText() {
            reads++;
            return text;
        }
    }
}
