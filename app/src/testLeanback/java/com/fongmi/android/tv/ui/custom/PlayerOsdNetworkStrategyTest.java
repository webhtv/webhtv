package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.AudioPlaybackDiagnostics;
import com.fongmi.android.tv.player.GpuLoadMonitor;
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

import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdNetworkStrategyTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdNetworkStrategyTest {

    private Locale originalLocale;
    private boolean originalDiagnostics;

    @Before
    public void enableDiagnostics() {
        originalLocale = Locale.getDefault();
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        Locale.setDefault(Locale.US);
        PlayerSetting.putOsdDiagnostics(true);
    }

    @After
    public void restoreSettings() {
        Locale.setDefault(originalLocale);
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
    }

    @Test
    public void nonExoRemotePlaybackDoesNotComputeTheHiddenStrategy() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind();
            assertFalse(fixture.main.getText().toString().contains("动态网络保护"));
            fixture.assertNoStrategyWork("non-exo-" + type);
        }
    }

    @Test
    public void localExoPlaybackDoesNotComputeTheHiddenStrategy() {
        for (String url : new String[]{"file:///storage/movie.mkv", "content://media/42", "/storage/movie.mkv"}) {
            Fixture fixture = new Fixture();
            fixture.source.url = url;
            for (int i = 0; i < 5; i++) fixture.bind();
            assertFalse(fixture.main.getText().toString().contains("动态网络保护"));
            assertTrue(fixture.main.getText().toString().contains("网络  本地文件 / 不检测网速"));
            fixture.assertNoStrategyWork("local-exo");
        }
    }

    @Test
    public void remoteExoKeepsReadingAndFormattingTheLatestStrategy() {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.assertStrategy("正常 / 可支撑 1.25x / 当前 0.85x");
        fixture.source.status = "手动倍速时停用";
        fixture.source.supportedSpeed = 1.5f;
        fixture.source.effectiveSpeed = 2f;
        fixture.bind();
        fixture.assertStrategy("手动倍速时停用 / 可支撑 1.50x / 当前 2.00x");
        assertEquals(2, fixture.source.statusReads);
        assertEquals(2, fixture.source.supportedReads);
        assertEquals(4, fixture.format.calls);
    }

    @Test
    public void switchingSourceOrKernelDoesNotRetainOrSuppressAStaleStrategy() {
        Fixture fixture = new Fixture();
        fixture.bind();
        fixture.assertStrategy("正常 / 可支撑 1.25x / 当前 0.85x");
        fixture.source.url = "file:///storage/movie.mkv";
        fixture.bind();
        assertFalse(fixture.main.getText().toString().contains("动态网络保护"));
        fixture.source.url = "https://example.invalid/movie.mkv";
        fixture.source.type = PlayerSetting.MPV;
        fixture.bind();
        assertFalse(fixture.main.getText().toString().contains("动态网络保护"));
        fixture.source.type = PlayerSetting.EXO;
        fixture.source.supportedSpeed = 3f;
        fixture.bind();
        fixture.assertStrategy("正常 / 可支撑 3.00x / 当前 0.85x");
        assertEquals(2, fixture.source.statusReads);
        assertEquals(2, fixture.source.supportedReads);
        assertEquals(4, fixture.format.calls);
    }

    @Test
    public void emptyStatusAndLocaleChangesKeepTheVisibleRowFormat() {
        Fixture fixture = new Fixture();
        fixture.source.status = "";
        fixture.bind();
        fixture.assertStrategy("可支撑 1.25x / 当前 0.85x");
        Locale.setDefault(Locale.GERMANY);
        fixture.source.supportedSpeed = 1.5f;
        fixture.bind();
        fixture.assertStrategy("可支撑 1,50x / 当前 0,85x");
        assertEquals(2, fixture.source.statusReads);
        assertEquals(2, fixture.source.supportedReads);
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerShadow source = Shadow.extract(player);
        final CountingFormat format = new CountingFormat();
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
            ReflectionHelpers.setField(controller, "networkProtectionRatioFormat", format);
            ReflectionHelpers.setField(controller, "networkProtectionRatioLocale", Locale.getDefault());
            ReflectionHelpers.setField(controller, "diagnosticsVisible", true);
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1280, 720);
        }

        void bind() {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void assertNoStrategyWork(String scenario) {
            System.out.println("c38-hidden-strategy scenario=" + scenario + " formats=" + format.calls
                    + " statusReads=" + source.statusReads + " supportedReads=" + source.supportedReads);
            assertEquals("a hidden strategy must not format either ratio", 0, format.calls);
            assertEquals(0, source.statusReads);
            assertEquals(0, source.supportedReads);
        }

        void assertStrategy(String value) {
            assertTrue(main.getText().toString(), main.getText().toString().contains("动态网络保护  " + value));
        }
    }

    private static final class CountingFormat extends DecimalFormat {
        int calls;

        CountingFormat() {
            super("0.00x");
        }

        @Override
        public StringBuffer format(double value, StringBuffer result, FieldPosition position) {
            calls++;
            return super.format(value, result, position);
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.EXO;
        String url = "https://example.invalid/movie.mkv";
        String status = "正常";
        float supportedSpeed = 1.25f;
        float effectiveSpeed = 0.85f;
        int statusReads;
        int supportedReads;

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
        protected String getNetworkProtectionText() { statusReads++; return status; }

        @Implementation
        protected float getNetworkProtectionSupportedSpeed() { supportedReads++; return supportedSpeed; }

        @Implementation
        protected float getEffectiveSpeed() { return effectiveSpeed; }
    }

    @Implements(PlayerOsdController.class)
    public static class ControllerShadow {
        @Implementation
        protected void startDiagnosticsSampling(PlayerManager player) { }

        @Implementation
        protected void stopDiagnosticsSampling() { }
    }

    @Implements(GpuLoadMonitor.class)
    public static class GpuShadow {
        @Implementation
        protected void requestSample() { }
    }

    @Implements(PlaybackPanelResourceMonitor.class)
    public static class ResourceShadow {
        @Implementation
        protected void requestSample() { }
    }
}
