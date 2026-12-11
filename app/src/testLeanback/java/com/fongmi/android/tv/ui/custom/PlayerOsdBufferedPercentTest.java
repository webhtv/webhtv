package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.AudioPlaybackDiagnostics;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.PlayerEngine;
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

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdBufferedPercentTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdBufferedPercentTest {

    private boolean originalDiagnostics;
    private Locale originalLocale;

    @Before
    public void enableDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        originalLocale = Locale.getDefault();
        PlayerSetting.putOsdDiagnostics(true);
        Locale.setDefault(Locale.US);
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
    }

    @Test
    public void fivePositiveRefreshesPerKernelReadPercentageOnceEach() {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertBuffer("12.0 s / 37%");
            assertEquals(5, fixture.source.durationReads);
            System.out.println("c44-buffer-percent type=" + type + " binds=5 reads=" + fixture.source.percentageReads);
            assertEquals("one current percentage per diagnostics refresh", 5, fixture.source.percentageReads);
        }
    }

    @Test
    public void nextRefreshUsesTheLatestPercentageWithoutCaching() {
        Fixture fixture = new Fixture();
        int[] values = {37, 80, 0, -1, 100};
        String[] displays = {"12.0 s / 37%", "12.0 s / 80%", "12.0 s", "12.0 s", "12.0 s / 100%"};
        for (int i = 0; i < values.length; i++) {
            fixture.source.percentage = values[i];
            fixture.bind(fixture.player);
            fixture.assertBuffer(displays[i]);
        }
        assertEquals(5, fixture.source.durationReads);
        assertEquals(5, fixture.source.percentageReads);
    }

    @Test
    public void zeroNegativeAndPositiveBoundariesKeepExistingDisplayRules() {
        Fixture fixture = new Fixture();
        int[] values = {0, -1, Integer.MIN_VALUE, 1, 99, 100, 101, Integer.MAX_VALUE};
        String[] displays = {"12.0 s", "12.0 s", "12.0 s", "12.0 s / 1%", "12.0 s / 99%",
                "12.0 s / 100%", "12.0 s / 101%", "12.0 s / 2147483647%"};
        for (int i = 0; i < values.length; i++) {
            fixture.source.percentage = values[i];
            fixture.bind(fixture.player);
            fixture.assertBuffer(displays[i]);
        }
        assertEquals(values.length, fixture.source.percentageReads);
    }

    @Test
    public void durationAndPercentageStayFreshAndKeepDurationFirstReadOrder() {
        Fixture fixture = new Fixture();
        long[] durations = {0, -1, 1_000, 12_000};
        String[] displays = {"37%", "37%", "1.0 s / 37%", "12.0 s / 37%"};
        for (int i = 0; i < durations.length; i++) {
            fixture.source.duration = durations[i];
            fixture.source.readOrder.setLength(0);
            fixture.bind(fixture.player);
            fixture.assertBuffer(displays[i]);
            assertEquals("duration then one percentage read", "DP", fixture.source.readOrder.toString());
        }
        assertEquals(durations.length, fixture.source.durationReads);
        assertEquals(durations.length, fixture.source.percentageReads);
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
        assertEquals(0, fixture.source.durationReads);
        assertEquals(0, fixture.source.percentageReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.percentage = 81;
        fixture.bind(fixture.player);
        fixture.assertBuffer("12.0 s / 81%");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.source.durationReads);
        assertEquals(1, fixture.source.percentageReads);
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerShadow source = Shadow.extract(player);
        final PlayerOsdController controller;
        final TextView main;
        final View panel;

        Fixture() {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            main = root.findViewById(R.id.osdDiagnostics);
            panel = root.findViewById(R.id.osdDiagnosticsPanel);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight), main,
                    root.findViewById(R.id.osdMiniProgress), new PlayerOsdController.Source() {
                        @Override
                        public PlayerManager getPlayer() { return player; }

                        @Override
                        public String getTitle() { return ""; }
                    }, 14f);
            ReflectionHelpers.setField(controller, "diagnosticsVisible", true);
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1280, 720);
        }

        void bind(PlayerManager player) {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void assertBuffer(String expected) {
            for (String line : main.getText().toString().split("\n")) {
                if (!line.startsWith("播放  ")) continue;
                int end = line.indexOf(" / 重缓冲 ");
                assertEquals("播放  就绪(READY) / " + expected, line.substring(0, end));
                return;
            }
            fail("missing playback diagnostics row");
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.MPV;
        int percentage = 37;
        long duration = 12_000;
        int percentageReads;
        int durationReads;
        final StringBuilder readOrder = new StringBuilder();

        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) { }

        @Implementation
        protected boolean isExo() { return type == PlayerSetting.EXO; }

        @Implementation
        protected boolean isIjk() { return type == PlayerSetting.IJK; }

        @Implementation
        protected boolean isMpv() { return type == PlayerSetting.MPV; }

        @Implementation
        protected int getPlayerType() { return type; }

        @Implementation
        protected String getUrl() { return "file:///storage/movie.mkv"; }

        @Implementation
        protected int getPlaybackState() { return androidx.media3.common.Player.STATE_READY; }

        @Implementation
        protected long getBufferedDuration() {
            durationReads++;
            readOrder.append('D');
            return duration;
        }

        @Implementation
        protected int getBufferedPercentage() {
            percentageReads++;
            readOrder.append('P');
            return percentage;
        }

        @Implementation
        protected AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() {
            return AudioPlaybackDiagnostics.Snapshot.empty();
        }

        @Implementation
        protected PlayerEngine.VideoPlaybackDetails getVideoPlaybackDetails() {
            return PlayerEngine.VideoPlaybackDetails.empty();
        }
    }
}
