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
        PlayerOsdDroppedFramesReuseTest.PlayerShadow.class,
        PlayerOsdDroppedFramesReuseTest.AnalyticsShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdDroppedFramesReuseTest {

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
    }

    @After
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
        AnalyticsShadow.playedMs = 0;
        AnalyticsShadow.rate = 0;
    }

    @Test
    public void fiveNonExoRefreshesReadOneDroppedCountEach() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertDropped("0");
            assertEquals("正常", fixture.row("结论"));
            System.out.println("c47-dropped-count type=" + type + " binds=5 reads=" + fixture.source.droppedReads);
            assertEquals("playback text and verdict share one current count", 5, fixture.source.droppedReads);
        }
    }

    @Test
    public void nextRefreshReadsNewCountsAndKeepsRawThreshold() {
        Fixture fixture = new Fixture();
        long[] counts = {59, 60, 0, 61};
        String[] displays = {"59", "60", "0", "61"};
        String[] verdicts = {"正常", "掉帧较多，可能是解码或渲染压力", "正常", "掉帧较多，可能是解码或渲染压力"};
        for (int i = 0; i < counts.length; i++) {
            fixture.source.dropped = counts[i];
            fixture.bind(fixture.player);
            fixture.assertDropped(displays[i]);
            assertEquals(verdicts[i], fixture.row("结论"));
        }
        assertEquals(counts.length, fixture.source.droppedReads);
    }

    @Test
    public void exoBeforeThirtySecondsStillUsesRawCountNotTheRate() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.EXO;
        AnalyticsShadow.playedMs = 29_999;
        AnalyticsShadow.rate = 7.0;
        fixture.source.dropped = 59;
        fixture.bind(fixture.player);
        fixture.assertDropped("59（7.0/秒）");
        assertEquals("正常", fixture.row("结论"));
        fixture.source.dropped = 60;
        fixture.bind(fixture.player);
        fixture.assertDropped("60（7.0/秒）");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(2, fixture.source.droppedReads);
    }

    @Test
    public void exoAtThirtySecondsKeepsTheRateBoundaryInsteadOfRawTotal() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.EXO;
        AnalyticsShadow.playedMs = 30_000;
        fixture.source.dropped = 100;
        AnalyticsShadow.rate = 3.9;
        fixture.bind(fixture.player);
        fixture.assertDropped("100（3.9/秒）");
        assertEquals("正常", fixture.row("结论"));
        fixture.source.dropped = 0;
        AnalyticsShadow.rate = 4.0;
        fixture.bind(fixture.player);
        fixture.assertDropped("0（4.0/秒）");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        AnalyticsShadow.playedMs = 30_001;
        AnalyticsShadow.rate = 4.1;
        fixture.bind(fixture.player);
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(3, fixture.source.droppedReads);
    }

    @Test
    public void audioFailureStillTakesPriorityOverDroppedFrames() {
        Fixture fixture = new Fixture();
        fixture.source.dropped = 1_000;
        fixture.source.audio = new AudioPlaybackDiagnostics.Snapshot(null, null,
                AudioPlaybackDiagnostics.DecodeMode.UNKNOWN, "", AudioPlaybackDiagnostics.OutputMode.UNKNOWN,
                0, 0, false, "decoder-runtime", null, AudioPlaybackDiagnostics.RuntimeState.FAILED,
                AudioPlaybackDiagnostics.FailureReason.DECODER_RUNTIME);
        fixture.bind(fixture.player);
        fixture.assertDropped("1000");
        assertEquals("音频链路失败，先看音频和错误行", fixture.row("结论"));
        assertEquals(1, fixture.source.droppedReads);
        fixture.source.audio = AudioPlaybackDiagnostics.Snapshot.empty();
        fixture.bind(fixture.player);
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(2, fixture.source.droppedReads);
    }

    @Test
    public void hiddenOrMissingPlayerDoesNotReadCountUntilRestored() {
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
        assertEquals(0, fixture.source.droppedReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.dropped = 60;
        fixture.bind(fixture.player);
        fixture.assertDropped("60");
        assertEquals("掉帧较多，可能是解码或渲染压力", fixture.row("结论"));
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.source.droppedReads);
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
        int type = PlayerSetting.MPV;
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

        @Implementation
        protected static long playTimeMs() { return playedMs; }

        @Implementation
        protected static double droppedFramesPerSecond() { return rate; }
    }
}
