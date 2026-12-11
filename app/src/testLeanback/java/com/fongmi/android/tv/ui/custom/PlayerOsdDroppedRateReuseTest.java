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
import com.fongmi.android.tv.player.exo.PlaybackAnalyticsListener;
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
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdDroppedRateReuseTest.PlayerShadow.class,
        PlayerOsdDroppedRateReuseTest.AnalyticsShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdDroppedRateReuseTest {

    private boolean originalDiagnostics;
    private Locale originalLocale;
    private PlaybackAnalyticsListener.Snapshot originalSnapshot;

    @Before
    public void enableDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        originalLocale = Locale.getDefault();
        originalSnapshot = PlaybackAnalyticsListener.getSnapshot();
        PlayerSetting.putOsdDiagnostics(true);
        Locale.setDefault(Locale.US);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", PlaybackAnalyticsListener.Snapshot.empty());
        AnalyticsShadow.playedMs = 0;
        AnalyticsShadow.rate = 0;
        AnalyticsShadow.rateReads = 0;
        AnalyticsShadow.playTimeReads = 0;
    }

    @After
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
        AnalyticsShadow.playedMs = 0;
        AnalyticsShadow.rate = 0;
        AnalyticsShadow.rateReads = 0;
        AnalyticsShadow.playTimeReads = 0;
    }

    @Test
    public void fiveExoRefreshesShareRateBetweenPlaybackAndVerdict() {
        Fixture fixture = new Fixture();
        AnalyticsShadow.playedMs = 30_000;
        AnalyticsShadow.rate = 4.0;
        fixture.source.dropped = 120;
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        fixture.assertDropped("120（4.0/秒）");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(5, fixture.source.droppedReads);
        assertEquals(5, AnalyticsShadow.playTimeReads);
        System.out.println("c52-dropped-rate binds=5 reads=" + AnalyticsShadow.rateReads);
        assertEquals("playback and verdict share the current unrounded rate", 5, AnalyticsShadow.rateReads);
    }

    @Test
    public void nextRefreshUsesNewUnroundedRateAtAndAfterThirtySeconds() {
        Fixture fixture = new Fixture();
        fixture.source.dropped = 1_000;
        long[] times = {30_000, 30_000, 30_001, 60_000};
        double[] rates = {3.96, 4.0, 4.1, 0.0};
        String[] displays = {"1000（4.0/秒）", "1000（4.0/秒）", "1000（4.1/秒）", "1000（0.0/秒）"};
        String[] verdicts = {"正常", "掉帧较多，可能是解码或渲染压力", "掉帧较多，可能是解码或渲染压力", "正常"};
        for (int i = 0; i < rates.length; i++) {
            AnalyticsShadow.playedMs = times[i];
            AnalyticsShadow.rate = rates[i];
            fixture.bind(fixture.player);
            fixture.assertDropped(displays[i]);
            assertEquals(verdicts[i], fixture.row("结论"));
        }
        assertEquals(4, AnalyticsShadow.playTimeReads);
        assertEquals(4, AnalyticsShadow.rateReads);
    }

    @Test
    public void shortExoPlaybackStillUsesRawCountAndReadsRateOnlyForText() {
        Fixture fixture = new Fixture();
        AnalyticsShadow.playedMs = 29_999;
        AnalyticsShadow.rate = 7.0;
        fixture.source.dropped = 59;
        fixture.bind(fixture.player);
        fixture.assertDropped("59（7.0/秒）");
        assertEquals("正常", fixture.row("结论"));
        fixture.source.dropped = 60;
        AnalyticsShadow.rate = 0.0;
        fixture.bind(fixture.player);
        fixture.assertDropped("60（0.0/秒）");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(2, AnalyticsShadow.playTimeReads);
        assertEquals(2, AnalyticsShadow.rateReads);
    }

    @Test
    public void nonExoKernelsNeverQueryExoRateOrPlayedTime() {
        AnalyticsShadow.playedMs = 60_000;
        AnalyticsShadow.rate = 9.0;
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            fixture.source.dropped = 59;
            fixture.bind(fixture.player);
            fixture.assertDropped("59");
            assertEquals("正常", fixture.row("结论"));
            fixture.source.dropped = 60;
            fixture.bind(fixture.player);
            fixture.assertDropped("60");
            assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        }
        assertEquals(0, AnalyticsShadow.playTimeReads);
        assertEquals(0, AnalyticsShadow.rateReads);
    }

    @Test
    public void switchingKernelsRestoresFreshRateWithoutCaching() {
        Fixture fixture = new Fixture();
        AnalyticsShadow.playedMs = 30_000;
        AnalyticsShadow.rate = 4.2;
        fixture.bind(fixture.player);
        fixture.assertDropped("0（4.2/秒）");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        fixture.source.type = PlayerSetting.MPV;
        AnalyticsShadow.rate = 9.0;
        fixture.bind(fixture.player);
        fixture.assertDropped("0");
        assertEquals("正常", fixture.row("结论"));
        fixture.source.type = PlayerSetting.EXO;
        AnalyticsShadow.rate = 1.2;
        fixture.bind(fixture.player);
        fixture.assertDropped("0（1.2/秒）");
        assertEquals("正常", fixture.row("结论"));
        assertEquals(2, AnalyticsShadow.playTimeReads);
        assertEquals(2, AnalyticsShadow.rateReads);
    }

    @Test
    public void audioFailureRetainsPriorityAndPlayedTimeRemainsLazy() {
        Fixture fixture = new Fixture();
        AnalyticsShadow.playedMs = 60_000;
        AnalyticsShadow.rate = 8.0;
        fixture.source.audio = new AudioPlaybackDiagnostics.Snapshot(null, null,
                AudioPlaybackDiagnostics.DecodeMode.UNKNOWN, "", AudioPlaybackDiagnostics.OutputMode.UNKNOWN,
                0, 0, false, "decoder-runtime", null, AudioPlaybackDiagnostics.RuntimeState.FAILED,
                AudioPlaybackDiagnostics.FailureReason.DECODER_RUNTIME);
        fixture.bind(fixture.player);
        fixture.assertDropped("0（8.0/秒）");
        assertEquals("音频链路失败，先看音频和错误行", fixture.row("结论"));
        assertEquals(0, AnalyticsShadow.playTimeReads);
        assertEquals(1, AnalyticsShadow.rateReads);
        fixture.source.audio = AudioPlaybackDiagnostics.Snapshot.empty();
        AnalyticsShadow.rate = 4.0;
        fixture.bind(fixture.player);
        fixture.assertDropped("0（4.0/秒）");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(1, AnalyticsShadow.playTimeReads);
        assertEquals(2, AnalyticsShadow.rateReads);
    }

    @Test
    public void hiddenOrMissingPlayerDefersRateUntilVisibleAgain() {
        Fixture fixture = new Fixture();
        AnalyticsShadow.playedMs = 30_000;
        AnalyticsShadow.rate = 1.0;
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
        assertEquals(0, AnalyticsShadow.playTimeReads);
        assertEquals(0, AnalyticsShadow.rateReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        AnalyticsShadow.rate = 5.0;
        fixture.bind(fixture.player);
        fixture.assertDropped("0（5.0/秒）");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, AnalyticsShadow.playTimeReads);
        assertEquals(1, AnalyticsShadow.rateReads);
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

        String row(String label) {
            String prefix = label + "  ";
            for (String line : main.getText().toString().split("\\n")) {
                if (line.startsWith(prefix)) return line.substring(prefix.length());
            }
            fail("missing diagnostic row: " + label);
            return "";
        }

        void assertDropped(String expected) {
            String playback = row("播放");
            int at = playback.indexOf("掉帧 ");
            assertTrue(playback, at >= 0);
            assertEquals("掉帧 " + expected, playback.substring(at));
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.EXO;
        long dropped;
        int droppedReads;
        AudioPlaybackDiagnostics.Snapshot audio = AudioPlaybackDiagnostics.Snapshot.empty();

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
        protected long getDroppedFrames() { droppedReads++; return dropped; }

        @Implementation
        protected AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() { return audio; }

        @Implementation
        protected PlayerEngine.VideoPlaybackDetails getVideoPlaybackDetails() {
            return PlayerEngine.VideoPlaybackDetails.empty();
        }
    }

    @Implements(PlaybackAnalyticsListener.class)
    public static class AnalyticsShadow {
        static long playedMs;
        static double rate;
        static int rateReads;
        static int playTimeReads;

        @Implementation
        protected static long playTimeMs() { playTimeReads++; return playedMs; }

        @Implementation
        protected static double droppedFramesPerSecond() { rateReads++; return rate; }
    }
}
