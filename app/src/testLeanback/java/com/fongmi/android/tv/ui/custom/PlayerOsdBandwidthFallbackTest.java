package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.PlayerManager;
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
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdNetworkStrategyTest.PlayerShadow.class,
        PlayerOsdBandwidthFallbackTest.FallbackObserver.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdBandwidthFallbackTest {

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
        setBandwidth(0);
    }

    @After
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
    }

    @Test
    public void observerCallsThroughToTheRealBandwidthFormatting() {
        Fixture fixture = new Fixture();
        String value = ReflectionHelpers.callInstanceMethod(fixture.controller, "getBandwidthEstimateText",
                ReflectionHelpers.ClassParameter.from(PlaybackAnalyticsListener.Snapshot.class, snapshot(500_000)));
        assertEquals("500Kbps", value);
        assertEquals("500Kbps", fixture.observer.lastResult);
        assertEquals(1, fixture.observer.calls);
    }

    @Test
    public void localExoDoesNotComputeTheUnusedFallback() {
        for (String url : new String[]{"file:///storage/movie.mkv", "content://media/42", "/storage/movie.mkv"}) {
            Fixture fixture = new Fixture();
            fixture.source.url = url;
            fixture.setSpeed(null, 50);
            setBandwidth(500_000);
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertNetwork("本地文件 / 不检测网速");
            System.out.println("c46-bandwidth scenario=local-exo binds=5 calls=" + fixture.observer.calls);
            assertEquals(0, fixture.observer.calls);
        }
    }

    @Test
    public void nonExoRemoteDoesNotComputeTheUnusedFallback() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            fixture.setSpeed("", 50);
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertNetwork("当前 -");
            System.out.println("c46-bandwidth scenario=non-exo-" + type + " binds=5 calls=" + fixture.observer.calls);
            assertEquals(0, fixture.observer.calls);
        }
    }

    @Test
    public void remoteExoKeepsLatestAnalyticsAndRealtimeFallbackOrder() {
        Fixture fixture = new Fixture();
        fixture.setSpeed("", 50);
        setBandwidth(500_000);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 500Kbps");
        setBandwidth(800_000);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 800Kbps");
        setBandwidth(0);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 410Kbps");
        fixture.setSpeed(null, 0);
        fixture.bind(fixture.player);
        fixture.assertNetwork("待采样");
        setBandwidth(-1);
        fixture.bind(fixture.player);
        fixture.assertNetwork("待采样");
        assertEquals(5, fixture.observer.calls);
    }

    @Test
    public void measuredSpeedTextKeepsPriorityAndSkipsFallback() {
        Fixture fixture = new Fixture();
        setBandwidth(500_000);
        fixture.setSpeed("42 KB/s", 50);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 42 KB/s");
        setBandwidth(800_000);
        fixture.setSpeed("84 KB/s", 100);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 84 KB/s");
        assertEquals(0, fixture.observer.calls);
        fixture.setSpeed("", 0);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 800Kbps");
        assertEquals(1, fixture.observer.calls);
    }

    @Test
    public void sourceAndKernelSwitchesDoNotRetainFallbackText() {
        Fixture fixture = new Fixture();
        setBandwidth(500_000);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 500Kbps");
        fixture.source.url = "file:///storage/movie.mkv";
        fixture.bind(fixture.player);
        fixture.assertNetwork("本地文件 / 不检测网速");
        fixture.source.url = "https://example.invalid/movie.mkv";
        fixture.source.type = PlayerSetting.MPV;
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 -");
        fixture.source.type = PlayerSetting.EXO;
        setBandwidth(900_000);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 900Kbps");
        assertEquals(2, fixture.observer.calls);
    }

    @Test
    public void hiddenOrMissingPlayerDoesNotComputeUntilRestored() {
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
        assertEquals(0, fixture.observer.calls);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        setBandwidth(700_000);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 700Kbps");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.observer.calls);
    }

    @Test
    public void singleNetworkJoinObserverCallsRealJoinWithoutChangingItsResult() {
        Fixture fixture = new Fixture();
        String single = ReflectionHelpers.callInstanceMethod(fixture.controller, "join",
                ReflectionHelpers.ClassParameter.from(String.class, " / "),
                ReflectionHelpers.ClassParameter.from(String[].class, new String[]{"当前 -"}));
        assertEquals("当前 -", single);
        assertEquals("当前 -", fixture.observer.lastNetworkJoinResult);
        assertEquals(1, fixture.observer.singleNetworkJoinCalls);
        String multiple = ReflectionHelpers.callInstanceMethod(fixture.controller, "join",
                ReflectionHelpers.ClassParameter.from(String.class, " / "),
                ReflectionHelpers.ClassParameter.from(String[].class, new String[]{"", "A", null, "B"}));
        assertEquals("A / B", multiple);
        assertEquals(1, fixture.observer.singleNetworkJoinCalls);
    }

    @Test
    public void fiveNonExoRemoteRefreshesDoNotJoinOneNetworkValue() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            fixture.setSpeed("42 KB/s", 42);
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertNetwork("当前 42 KB/s");
            assertEquals(0, fixture.observer.calls);
            System.out.println("c58-network type=" + type + " binds=5 singleJoins=" + fixture.observer.singleNetworkJoinCalls);
            assertEquals("a single nonempty network value needs no generic join", 0, fixture.observer.singleNetworkJoinCalls);
        }
    }

    @Test
    public void nonExoNetworkKeepsNullEmptyWhitespaceAndLatestSpeedText() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.MPV;
        String[] speeds = {null, "", " ", "42 KB/s", "84 KB/s"};
        String[] expected = {"当前 -", "当前 -", "当前  ", "当前 42 KB/s", "当前 84 KB/s"};
        for (int i = 0; i < speeds.length; i++) {
            fixture.setSpeed(speeds[i], 100);
            fixture.bind(fixture.player);
            fixture.assertNetwork(expected[i]);
        }
        assertEquals(0, fixture.observer.calls);
        assertEquals(0, fixture.observer.singleNetworkJoinCalls);
    }

    @Test
    public void kernelAndSourceSwitchesRetainAllNetworkBranchesWithoutSingleJoin() {
        Fixture fixture = new Fixture();
        fixture.setSpeed("", 0);
        setBandwidth(500_000);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 500Kbps");
        fixture.source.type = PlayerSetting.MPV;
        fixture.setSpeed("42 KB/s", 42);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 42 KB/s");
        fixture.source.url = "file:///storage/movie.mkv";
        fixture.bind(fixture.player);
        fixture.assertNetwork("本地文件 / 不检测网速");
        fixture.source.url = "https://example.invalid/movie.mkv";
        fixture.source.type = PlayerSetting.EXO;
        fixture.setSpeed("", 0);
        setBandwidth(900_000);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 900Kbps");
        fixture.source.type = PlayerSetting.IJK;
        fixture.setSpeed(null, 0);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 -");
        assertEquals(2, fixture.observer.calls);
        assertEquals(0, fixture.observer.singleNetworkJoinCalls);
    }

    @Test
    public void hiddenNonExoPanelDefersNetworkTextAndRestoresLatestSpeed() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.MPV;
        fixture.setSpeed("42 KB/s", 42);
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
        assertEquals(0, fixture.observer.singleNetworkJoinCalls);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.setSpeed("84 KB/s", 84);
        fixture.bind(fixture.player);
        fixture.assertNetwork("当前 84 KB/s");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(0, fixture.observer.calls);
        assertEquals(0, fixture.observer.singleNetworkJoinCalls);
    }

    private static PlaybackAnalyticsListener.Snapshot snapshot(long bandwidth) {
        return new PlaybackAnalyticsListener.Snapshot("", "", null, "", null,
                0, 0, 0, bandwidth, 0, 0, 0, 0, 0, false, "", "", null, "", "", false, "");
    }

    private static void setBandwidth(long bandwidth) {
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", snapshot(bandwidth));
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerOsdNetworkStrategyTest.PlayerShadow source = Shadow.extract(player);
        final PlayerOsdController controller;
        final FallbackObserver observer;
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
            observer = Shadow.extract(controller);
            ReflectionHelpers.setField(controller, "diagnosticsVisible", true);
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1280, 720);
        }

        void setSpeed(String text, long kbps) {
            ReflectionHelpers.setField(controller, "lastSpeedText", text);
            ReflectionHelpers.setField(controller, "lastSpeedKBps", kbps);
        }

        void bind(PlayerManager player) {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void assertNetwork(String expected) {
            for (String line : main.getText().toString().split("\n")) {
                if (!line.startsWith("网络  ")) continue;
                assertEquals("网络  " + expected, line);
                return;
            }
            fail("missing network diagnostics row");
        }
    }

    @Implements(PlayerOsdController.class)
    public static class FallbackObserver extends PlayerOsdNetworkStrategyTest.ControllerShadow {
        @RealObject PlayerOsdController real;
        int calls;
        String lastResult;
        int singleNetworkJoinCalls;
        String lastNetworkJoinResult;

        @Implementation
        protected String join(String separator, String... values) {
            boolean singleNetwork = values.length == 1 && values[0] != null && values[0].startsWith("当前 ");
            if (singleNetwork) singleNetworkJoinCalls++;
            String result = Shadow.directlyOn(real, PlayerOsdController.class, "join",
                    ReflectionHelpers.ClassParameter.from(String.class, separator),
                    ReflectionHelpers.ClassParameter.from(String[].class, values));
            if (singleNetwork) lastNetworkJoinResult = result;
            return result;
        }

        @Implementation
        protected String getBandwidthEstimateText(PlaybackAnalyticsListener.Snapshot snapshot) {
            calls++;
            lastResult = Shadow.directlyOn(real, PlayerOsdController.class, "getBandwidthEstimateText",
                    ReflectionHelpers.ClassParameter.from(PlaybackAnalyticsListener.Snapshot.class, snapshot));
            return lastResult;
        }
    }
}
