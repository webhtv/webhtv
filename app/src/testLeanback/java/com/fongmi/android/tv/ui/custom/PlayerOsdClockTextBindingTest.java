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
import org.robolectric.util.ReflectionHelpers;

import java.text.FieldPosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdClockTextBindingTest {

    private static final String[] ENTRIES = {"setTopRight", "setTopRightForControls"};
    private boolean originalTime;

    @Before
    public void enableTime() {
        originalTime = PlayerSetting.isOsdTime();
        PlayerSetting.putOsdTime(true);
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putOsdTime(originalTime);
    }

    @Test
    public void persistentClockNotifiesOnceForFiveEqualBindings() {
        assertStableBindings("setTopRight");
    }

    @Test
    public void controlsClockNotifiesOnceForFiveEqualBindings() {
        assertStableBindings("setTopRightForControls");
    }

    private static void assertStableBindings(String entrypoint) {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(entrypoint);
        fixture.assertClock("12:34:56", View.VISIBLE);
        assertEquals(5, fixture.format.calls);
        System.out.println("c37-clock-text entry=" + entrypoint + " formats="
                + fixture.format.calls + " notifications=" + fixture.watcher.changes);
        assertEquals("equal clock text must notify only once", 1, fixture.watcher.changes);
    }

    @Test
    public void alternatingEntrypointsCompareTheSameCurrentViewText() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 3; i++) {
            fixture.bind("setTopRight");
            fixture.bind("setTopRightForControls");
        }
        fixture.assertClock("12:34:56", View.VISIBLE);
        assertEquals(6, fixture.format.calls);
        assertEquals(1, fixture.watcher.changes);
    }

    @Test
    public void changedFormattedTextIsAppliedFromEitherEntrypoint() {
        for (String entrypoint : ENTRIES) {
            Fixture fixture = new Fixture();
            String[] displays = {"23:59:59", "00:00:00", "00:00:01", "23:59:58"};
            for (int i = 0; i < displays.length; i++) {
                fixture.format.applyPattern("'" + displays[i] + "'");
                fixture.bind(entrypoint);
                fixture.bind(entrypoint);
                fixture.assertClock(displays[i], View.VISIBLE);
                assertEquals(i + 1, fixture.watcher.changes);
            }
            assertEquals(8, fixture.format.calls);
        }
    }

    @Test
    public void externalTextChangesAndClearsAreRestoredFromEitherEntrypoint() {
        for (String entrypoint : ENTRIES) {
            Fixture fixture = new Fixture();
            fixture.bind(entrypoint);
            fixture.clock.setText("external clock text");
            fixture.watcher.changes = 0;
            fixture.bind(entrypoint);
            fixture.bind(entrypoint);
            fixture.assertClock("12:34:56", View.VISIBLE);
            assertEquals(1, fixture.watcher.changes);

            fixture.clock.setText(null);
            fixture.watcher.changes = 0;
            fixture.bind(entrypoint);
            fixture.bind(entrypoint);
            fixture.assertClock("12:34:56", View.VISIBLE);
            assertEquals(1, fixture.watcher.changes);
            assertEquals(5, fixture.format.calls);
        }
    }

    @Test
    public void equalPreexistingCharSequenceNeedsNoTextNotification() {
        for (String entrypoint : ENTRIES) {
            Fixture fixture = new Fixture();
            fixture.clock.setText(new StringBuilder("12:34:56"));
            fixture.watcher.changes = 0;
            for (int i = 0; i < 5; i++) fixture.bind(entrypoint);
            fixture.assertClock("12:34:56", View.VISIBLE);
            assertEquals(5, fixture.format.calls);
            assertEquals(0, fixture.watcher.changes);
        }
    }

    @Test
    public void hiddenPersistentClockAndForcedControlsKeepTheirVisibilityRules() {
        Fixture fixture = new Fixture();
        fixture.bind("setTopRight");
        PlayerSetting.putOsdTime(false);
        fixture.bind("setTopRight");
        fixture.assertClock("12:34:56", View.GONE);
        assertEquals(1, fixture.format.calls);

        fixture.bind("setTopRightForControls");
        fixture.bind("setTopRightForControls");
        fixture.assertClock("12:34:56", View.VISIBLE);
        assertEquals(3, fixture.format.calls);
        fixture.bind("setTopRight");
        fixture.assertClock("12:34:56", View.GONE);
        assertEquals(3, fixture.format.calls);

        PlayerSetting.putOsdTime(true);
        fixture.bind("setTopRight");
        fixture.assertClock("12:34:56", View.VISIBLE);
        fixture.clock.setVisibility(View.INVISIBLE);
        fixture.bind("setTopRightForControls");
        fixture.assertClock("12:34:56", View.VISIBLE);
        assertEquals(5, fixture.format.calls);
        assertEquals(1, fixture.watcher.changes);
    }

    private static final class Fixture {
        final RecordingFormat format = new RecordingFormat();
        final ChangeCounter watcher = new ChangeCounter();
        final TextView clock;
        final PlayerOsdController controller;

        Fixture() {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            clock = root.findViewById(R.id.osdTopRight);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), clock,
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight),
                    root.findViewById(R.id.osdDiagnostics), root.findViewById(R.id.osdMiniProgress),
                    new PlayerOsdController.Source() {
                        @Override
                        public PlayerManager getPlayer() { return null; }

                        @Override
                        public String getTitle() { return ""; }
                    }, 14f);
            ReflectionHelpers.setField(controller, "timeFormat", format);
            clock.addTextChangedListener(watcher);
        }

        void bind(String entrypoint) {
            ReflectionHelpers.callInstanceMethod(controller, entrypoint);
        }

        void assertClock(String text, int visibility) {
            assertEquals(text, clock.getText().toString());
            assertEquals(visibility, clock.getVisibility());
        }
    }

    private static final class RecordingFormat extends SimpleDateFormat {
        int calls;

        RecordingFormat() {
            super("'12:34:56'", Locale.US);
        }

        @Override
        public StringBuffer format(Date date, StringBuffer result, FieldPosition fieldPosition) {
            calls++;
            return super.format(date, result, fieldPosition);
        }
    }

    private static final class ChangeCounter implements TextWatcher {
        int changes;

        @Override
        public void beforeTextChanged(CharSequence text, int start, int count, int after) { }

        @Override
        public void onTextChanged(CharSequence text, int start, int before, int count) {
            changes++;
        }

        @Override
        public void afterTextChanged(Editable text) { }
    }
}
