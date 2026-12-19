package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.AudioPlaybackDiagnostics;
import com.fongmi.android.tv.player.PlaybackPanelResourceMonitor;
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
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdNetworkMetricsTest.PlayerShadow.class,
        PlayerOsdNetworkMetricsTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkMetricsTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdNetworkMetricsTest {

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
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
    }

    @Test
    public void localExoDoesNotReadNetworkOnlyRates() {
        for (String url : new String[]{"file:///storage/movie.mkv", "content://media/42", "/storage/movie.mkv"}) {
            Fixture fixture = new Fixture();
            fixture.source.url = url;
            fixture.setLastSpeed("42 KB/s");
            for (int i = 0; i < 5; i++) fixture.bind();
            fixture.assertNetwork("本地文件 / 不检测网速");
            fixture.assertNoExoOnlyRateReads("local-exo");
        }
    }

    @Test
    public void nonExoRemoteKeepsObservedSpeedWithoutReadingExoOnlyRates() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            fixture.setLastSpeed("42 KB/s");
            for (int i = 0; i < 5; i++) fixture.bind();
            fixture.assertNetwork("当前 42 KB/s");
            fixture.assertNoExoOnlyRateReads("non-exo-" + type);
        }
    }

    @Test
    public void remoteExoKeepsReadingLatestNetworkRates() {
        Fixture fixture = new Fixture();
        fixture.setLastSpeed("42 KB/s");
        fixture.source.consumption = 500_000;
        fixture.source.stableThroughput = 800_000;
        fixture.bind();
        fixture.assertNetwork("当前 42 KB/s / 消费需求 500Kbps / 稳定吞吐 800Kbps / 网络余量 +300Kbps");

        fixture.source.consumption = 300_000;
        fixture.source.stableThroughput = 600_000;
        fixture.bind();
        fixture.assertNetwork("当前 42 KB/s / 消费需求 300Kbps / 稳定吞吐 600Kbps / 网络余量 +300Kbps");
        assertEquals(2, fixture.source.consumptionReads);
        assertEquals(2, fixture.source.stableThroughputReads);
    }

    @Test
    public void sourceAndEngineSwitchesDoNotRetainOrSuppressNetworkRates() {
        Fixture fixture = new Fixture();
        fixture.setLastSpeed("42 KB/s");
        fixture.source.consumption = 500_000;
        fixture.source.stableThroughput = 800_000;
        fixture.bind();
        fixture.assertNetwork("当前 42 KB/s / 消费需求 500Kbps / 稳定吞吐 800Kbps / 网络余量 +300Kbps");
        assertEquals(1, fixture.source.consumptionReads);
        assertEquals(1, fixture.source.stableThroughputReads);

        fixture.source.url = "file:///storage/movie.mkv";
        fixture.bind();
        fixture.assertNetwork("本地文件 / 不检测网速");
        assertEquals(1, fixture.source.consumptionReads);
        assertEquals(1, fixture.source.stableThroughputReads);

        fixture.source.url = "https://example.invalid/movie.mkv";
        fixture.source.type = PlayerSetting.MPV;
        fixture.bind();
        fixture.assertNetwork("当前 42 KB/s");
        assertEquals(1, fixture.source.consumptionReads);
        assertEquals(1, fixture.source.stableThroughputReads);

        fixture.source.type = PlayerSetting.EXO;
        fixture.source.consumption = 250_000;
        fixture.source.stableThroughput = 600_000;
        fixture.bind();
        fixture.assertNetwork("当前 42 KB/s / 消费需求 250Kbps / 稳定吞吐 600Kbps / 网络余量 +350Kbps");
        assertEquals(2, fixture.source.consumptionReads);
        assertEquals(2, fixture.source.stableThroughputReads);
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerShadow source = Shadow.extract(player);
        final PlayerOsdController controller;
        final TextView main;

        Fixture() {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            main = root.findViewById(R.id.osdDiagnostics);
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

        void bind() {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void setLastSpeed(String text) {
            ReflectionHelpers.setField(controller, "lastSpeedText", text);
        }

        void assertNetwork(String text) {
            String display = main.getText().toString();
            assertTrue(display, display.contains("网络  " + text));
        }

        void assertNoExoOnlyRateReads(String scenario) {
            System.out.println("c39-network-metrics scenario=" + scenario + " consumptionReads="
                    + source.consumptionReads + " stableThroughputReads=" + source.stableThroughputReads);
            assertEquals("non-Exo/local rows do not use either Exo-only value", 0, source.consumptionReads);
            assertEquals(0, source.stableThroughputReads);
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.EXO;
        String url = "https://example.invalid/movie.mkv";
        long consumption = 500_000;
        long stableThroughput = 800_000;
        int consumptionReads;
        int stableThroughputReads;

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
        protected String getUrl() { return url; }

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

        @Implementation
        protected long getNetworkProtectionConsumption() { consumptionReads++; return consumption; }

        @Implementation
        protected long getNetworkProtectionStableThroughput() { stableThroughputReads++; return stableThroughput; }
    }

    @Implements(PlayerOsdController.class)
    public static class ControllerShadow {
        @Implementation
        protected void startDiagnosticsSampling(PlayerManager player) { }

        @Implementation
        protected void stopDiagnosticsSampling() { }
    }

    @Implements(PlaybackPanelResourceMonitor.class)
    public static class ResourceShadow {
        @Implementation
        protected void requestSample() { }
    }
}
