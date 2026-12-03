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
import com.fongmi.android.tv.player.exo.ExoFrameTimingMetrics;
import com.fongmi.android.tv.player.exo.ExoFrameSchedulingExperimentMetrics;
import com.fongmi.android.tv.player.exo.ExoFrameSchedulingExperimentPolicy;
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

import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdFrameTimingReuseTest.PlayerShadow.class,
        PlayerOsdFrameTimingReuseTest.TimingObserver.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdFrameTimingReuseTest {

    private boolean originalDiagnostics;
    private Locale originalLocale;
    private PlaybackAnalyticsListener.Snapshot originalSnapshot;
    private ExoFrameTimingMetrics timing;
    private ExoFrameSchedulingExperimentMetrics experiment;
    private ExoFrameSchedulingExperimentPolicy.Decision originalDecision;
    private final Map<String, Object> savedFields = new LinkedHashMap<>();

    @Before
    public void prepareDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        originalLocale = Locale.getDefault();
        originalSnapshot = PlaybackAnalyticsListener.getSnapshot();
        timing = ReflectionHelpers.getStaticField(PlaybackAnalyticsListener.class, "FRAME_TIMING_METRICS");
        experiment = ReflectionHelpers.getStaticField(PlaybackAnalyticsListener.class, "FRAME_SCHEDULING_METRICS");
        originalDecision = ReflectionHelpers.getField(experiment, "decision");
        for (String field : new String[]{"frameCount", "releaseFrameCount", "lateReleaseFrameCount",
                "maxLateReleaseUs", "totalReleaseJitterUs", "releaseJitterSampleCount",
                "lateBatchCount", "codecErrorCount"}) {
            savedFields.put(field, ReflectionHelpers.getField(timing, field));
        }
        PlayerSetting.putOsdDiagnostics(true);
        Locale.setDefault(Locale.US);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", PlaybackAnalyticsListener.Snapshot.empty());
        setTiming(0, 0, 0, 0, 0, 0, 0, 0);
        setExperiment(false, 50_000, false);
        TimingObserver.calls = 0;
    }

    @After
    public void restoreDiagnostics() {
        for (Map.Entry<String, Object> entry : savedFields.entrySet()) {
            ReflectionHelpers.setField(timing, entry.getKey(), entry.getValue());
        }
        ReflectionHelpers.setField(experiment, "decision", originalDecision);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        TimingObserver.calls = 0;
    }

    @Test
    public void observerCallsRealSnapshotAndExperimentCarriesThatSnapshot() {
        setTiming(2, 3, 1, 2, 2_500, 1, 12_000, 2);
        ExoFrameTimingMetrics.Snapshot direct = PlaybackAnalyticsListener.getFrameTimingSnapshot();
        ExoFrameTimingMetrics.Snapshot embedded = PlaybackAnalyticsListener.getFrameSchedulingExperimentSnapshot().timing();
        assertEquals(2, direct.frameCount());
        assertEquals(3, embedded.releaseFrameCount());
        assertEquals(1, embedded.codecErrorCount());
        assertEquals(2, embedded.lateReleaseFrameCount());
        assertEquals(6_000, embedded.averageReleaseJitterUs());
        assertEquals(direct, embedded);
        assertEquals(2, TimingObserver.calls);
    }

    @Test
    public void fiveExoRefreshesBuildOnlyOneTimingSnapshotEach() {
        Fixture fixture = new Fixture();
        setTiming(1, 0, 2, 0, 0, 0, 0, 0);
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        assertEquals("解码错误 2", fixture.row("帧调度"));
        System.out.println("c53-frame-timing binds=5 snapshots=" + TimingObserver.calls);
        assertEquals("reuse the timing already included in the experiment snapshot", 5, TimingObserver.calls);
    }

    @Test
    public void nextRefreshUpdatesTimingAndKeepsErrorLateReleaseBatchJitterPriority() {
        Fixture fixture = new Fixture();
        setTiming(1, 2, 3, 2, 2_500, 4, 12_000, 2);
        fixture.bind(fixture.player);
        assertEquals("解码错误 3", fixture.row("帧调度"));
        setTiming(1, 2, 0, 2, 2_500, 4, 12_000, 2);
        fixture.bind(fixture.player);
        assertEquals("释放滞后 2 帧 / 最大延迟 2.5ms", fixture.row("帧调度"));
        setTiming(1, 2, 0, 0, 0, 4, 12_000, 2);
        fixture.bind(fixture.player);
        assertEquals("调度滞后 4 批", fixture.row("帧调度"));
        setTiming(1, 2, 0, 0, 0, 0, 12_000, 2);
        fixture.bind(fixture.player);
        assertEquals("释放抖动 6.0ms", fixture.row("帧调度"));
        setTiming(0, 0, 0, 0, 0, 0, 0, 0);
        fixture.bind(fixture.player);
        assertFalse(fixture.main.getText().toString().contains("帧调度  "));
        assertEquals(5, TimingObserver.calls);
    }

    @Test
    public void jitterKeepsFiveMillisecondBoundaryAndRequiresSamples() {
        Fixture fixture = new Fixture();
        long[] totals = {9_998, 10_000, 10_002};
        for (long total : totals) {
            setTiming(0, 2, 0, 0, 0, 0, total, 2);
            fixture.bind(fixture.player);
            if (total < 10_000) assertFalse(fixture.main.getText().toString().contains("帧调度  "));
            else assertEquals("释放抖动 5.0ms", fixture.row("帧调度"));
        }
        setTiming(0, 2, 0, 0, 0, 0, 10_000, 0);
        fixture.bind(fixture.player);
        assertFalse(fixture.main.getText().toString().contains("帧调度  "));
        assertEquals(4, TimingObserver.calls);
    }

    @Test
    public void experimentLabelStaysFreshWithAndWithoutTimingWarnings() {
        Fixture fixture = new Fixture();
        setExperiment(true, 75_000, true);
        fixture.bind(fixture.player);
        assertEquals("帧调度A/B 75ms / 耗时推进开", fixture.row("帧调度"));
        setExperiment(true, 100_000, false);
        setTiming(1, 0, 1, 0, 0, 0, 0, 0);
        fixture.bind(fixture.player);
        assertEquals("帧调度A/B 100ms / 耗时推进关 / 解码错误 1", fixture.row("帧调度"));
        setExperiment(false, 50_000, false);
        fixture.bind(fixture.player);
        assertEquals("解码错误 1", fixture.row("帧调度"));
        assertEquals(3, TimingObserver.calls);
    }

    @Test
    public void nonExoKernelsSkipTimingAndSwitchingBackReadsFreshSnapshot() {
        Fixture fixture = new Fixture();
        setTiming(1, 0, 1, 0, 0, 0, 0, 0);
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            fixture.source.type = type;
            fixture.bind(fixture.player);
            assertFalse(fixture.main.getText().toString().contains("帧调度  "));
        }
        assertEquals(0, TimingObserver.calls);
        fixture.source.type = PlayerSetting.EXO;
        setTiming(1, 0, 2, 0, 0, 0, 0, 0);
        fixture.bind(fixture.player);
        assertEquals("解码错误 2", fixture.row("帧调度"));
        assertEquals(1, TimingObserver.calls);
    }

    @Test
    public void hiddenOrMissingPlayerDoesNotSnapshotUntilRestored() {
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
        assertEquals(0, TimingObserver.calls);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        setTiming(1, 0, 4, 0, 0, 0, 0, 0);
        fixture.bind(fixture.player);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals("解码错误 4", fixture.row("帧调度"));
        assertEquals(1, TimingObserver.calls);
    }

    private void setTiming(long frames, long releases, int errors, long lateReleases,
                           long maxLateUs, int lateBatches, long jitterTotalUs, long jitterSamples) {
        ReflectionHelpers.setField(timing, "frameCount", frames);
        ReflectionHelpers.setField(timing, "releaseFrameCount", releases);
        ReflectionHelpers.setField(timing, "codecErrorCount", errors);
        ReflectionHelpers.setField(timing, "lateReleaseFrameCount", lateReleases);
        ReflectionHelpers.setField(timing, "maxLateReleaseUs", maxLateUs);
        ReflectionHelpers.setField(timing, "lateBatchCount", lateBatches);
        ReflectionHelpers.setField(timing, "totalReleaseJitterUs", jitterTotalUs);
        ReflectionHelpers.setField(timing, "releaseJitterSampleCount", jitterSamples);
    }

    private void setExperiment(boolean applied, long thresholdUs, boolean duration) {
        ReflectionHelpers.setField(experiment, "decision", new ExoFrameSchedulingExperimentPolicy.Decision(
                new ExoFrameSchedulingExperimentPolicy.RendererSettings(thresholdUs, duration),
                null, applied, null, null, "", false, false));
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
            for (String line : main.getText().toString().split("\n")) {
                if (line.startsWith(prefix)) return line.substring(prefix.length());
            }
            fail("missing diagnostic row: " + label);
            return "";
        }

    }

    @Implements(value = ExoFrameTimingMetrics.class, isInAndroidSdk = false)
    public static class TimingObserver {
        static int calls;
        @RealObject ExoFrameTimingMetrics real;

        @Implementation
        protected ExoFrameTimingMetrics.Snapshot snapshot() {
            calls++;
            return Shadow.directlyOn(real, ExoFrameTimingMetrics.class, "snapshot");
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.EXO;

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
        protected AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() {
            return AudioPlaybackDiagnostics.Snapshot.empty();
        }

        @Implementation
        protected PlayerEngine.VideoPlaybackDetails getVideoPlaybackDetails() {
            return PlayerEngine.VideoPlaybackDetails.empty();
        }
    }
}
