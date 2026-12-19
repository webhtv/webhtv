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
import org.robolectric.util.ReflectionHelpers;

import java.text.FieldPosition;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdClockBindingTest {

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
    public void persistentClockReusesOneDateAcrossFiveRealBindings() {
        assertReuse("setTopRight");
    }

    @Test
    public void controlsClockReusesOneDateAcrossFiveRealBindings() {
        assertReuse("setTopRightForControls");
    }

    private static void assertReuse(String entrypoint) {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(entrypoint);
        System.out.println("c35-date-identity entry=" + entrypoint + " calls=" + fixture.format.calls + " dates=" + fixture.format.dates.size());
        assertEquals(5, fixture.format.calls);
        assertEquals("stable clock bindings must reuse their Date input", 1, fixture.format.dates.size());
        assertEquals(View.VISIBLE, fixture.clock.getVisibility());
        assertEquals(fixture.format.lastOutput, fixture.clock.getText().toString());
    }

    @Test
    public void bothEntrypointsShareTheSameDateWithoutSkippingFormatting() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 3; i++) {
            fixture.bind("setTopRight");
            fixture.bind("setTopRightForControls");
        }
        assertEquals(6, fixture.format.calls);
        assertEquals(1, fixture.format.dates.size());
    }

    @Test
    public void hiddenPersistentClockDoesNotFormatButControlsStillForceTime() {
        Fixture fixture = new Fixture();
        PlayerSetting.putOsdTime(false);
        fixture.bind("setTopRight");
        assertEquals(View.GONE, fixture.clock.getVisibility());
        assertEquals(0, fixture.format.calls);
        fixture.bind("setTopRightForControls");
        assertEquals(View.VISIBLE, fixture.clock.getVisibility());
        assertEquals(1, fixture.format.calls);
        PlayerSetting.putOsdTime(true);
        fixture.bind("setTopRight");
        assertEquals(View.VISIBLE, fixture.clock.getVisibility());
        assertEquals(2, fixture.format.calls);
    }

    @Test
    public void bothEntrypointsReplacePreviouslyFormattedTimeWithCurrentWallTime() {
        Fixture fixture = new Fixture();
        for (String entrypoint : new String[]{"setTopRight", "setTopRightForControls"}) {
            fixture.formatAt(0L);
            long before = System.currentTimeMillis();
            fixture.bind(entrypoint);
            long after = System.currentTimeMillis();
            assertTrue("binding must supply a fresh wall-clock value",
                    fixture.format.lastMillis >= Math.min(before, after)
                            && fixture.format.lastMillis <= Math.max(before, after));
            assertEquals(fixture.format.lastOutput, fixture.clock.getText().toString());
            System.out.println("c35-wall-clock entry=" + entrypoint + " before=" + before
                    + " sampled=" + fixture.format.lastMillis + " after=" + after);
        }
        assertEquals(1, fixture.format.dates.size());
    }

    @Test
    public void suppliedTimeTracksSecondsMidnightAndBackwardAdjustment() {
        Fixture fixture = new Fixture();
        assertEquals("23:59:59", fixture.formatAt(86_399_000L));
        assertEquals("00:00:00", fixture.formatAt(86_400_000L));
        assertEquals("00:00:01", fixture.formatAt(86_401_000L));
        assertEquals("23:59:58", fixture.formatAt(86_398_000L));
        assertEquals(86_398_000L, fixture.format.lastMillis);
        assertEquals(1, fixture.format.dates.size());
    }

    @Test
    public void existingFormatterTimeZoneAndLocaleContinueToDetermineText() {
        Fixture fixture = new Fixture();
        RecordingFormat localized = new RecordingFormat(Locale.GERMANY, "GMT+08:00");
        ReflectionHelpers.setField(fixture.controller, "timeFormat", localized);
        assertEquals("08:00:00", fixture.formatAt(0));
        assertEquals("09:01:01", fixture.formatAt(3_661_000L));
        assertEquals(2, localized.calls);
        assertEquals(1, localized.dates.size());
    }

    private static final class Fixture {
        final RecordingFormat format = new RecordingFormat(Locale.US, "UTC");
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
        }

        void bind(String entrypoint) {
            ReflectionHelpers.callInstanceMethod(controller, entrypoint);
        }

        String formatAt(long millis) {
            return ReflectionHelpers.callInstanceMethod(controller, "formatTime",
                    ReflectionHelpers.ClassParameter.from(long.class, millis));
        }
    }

    private static final class RecordingFormat extends SimpleDateFormat {
        final Set<Date> dates = Collections.newSetFromMap(new IdentityHashMap<>());
        int calls;
        long lastMillis;
        String lastOutput;

        RecordingFormat(Locale locale, String zone) {
            super("HH:mm:ss", locale);
            setTimeZone(TimeZone.getTimeZone(zone));
        }

        @Override
        public StringBuffer format(Date date, StringBuffer result, FieldPosition fieldPosition) {
            calls++;
            dates.add(date);
            lastMillis = date.getTime();
            StringBuffer formatted = super.format(date, result, fieldPosition);
            lastOutput = formatted.toString();
            return formatted;
        }
    }
}
