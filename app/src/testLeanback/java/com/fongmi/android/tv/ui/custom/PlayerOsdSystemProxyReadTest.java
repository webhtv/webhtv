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
import com.fongmi.android.tv.setting.Setting;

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
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdSystemProxyReadTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdSystemProxyReadTest {

    private boolean originalDiagnostics;
    private boolean originalAppProxy;
    private Locale originalLocale;
    private PlaybackAnalyticsListener.Snapshot originalSnapshot;
    private Properties originalProperties;

    @Before
    public void prepareDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        originalAppProxy = Setting.isShellProxy();
        originalLocale = Locale.getDefault();
        originalSnapshot = PlaybackAnalyticsListener.getSnapshot();
        originalProperties = System.getProperties();
        PlayerSetting.putOsdDiagnostics(true);
        Setting.putShellProxy(false);
        Locale.setDefault(Locale.US);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", PlaybackAnalyticsListener.Snapshot.empty());
    }

    @After
    public void restoreState() {
        System.setProperties(originalProperties);
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Setting.putShellProxy(originalAppProxy);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
    }

    @Test
    public void propertyObserverCountsRealSystemLookupsAndPreservesValues() {
        CountingProperties properties = new CountingProperties(originalProperties);
        properties.proxy("proxy.invalid", "8080");
        try {
            System.setProperties(properties);
            assertEquals("proxy.invalid", System.getProperty("http.proxyHost"));
            assertEquals("8080", System.getProperty("http.proxyPort"));
            assertEquals(originalProperties.getProperty("java.version"), System.getProperty("java.version"));
            properties.proxy(null, "");
            assertNull(System.getProperty("http.proxyHost"));
            assertEquals("", System.getProperty("http.proxyPort"));
        } finally {
            System.setProperties(originalProperties);
        }
        assertEquals(2, properties.hostReads);
        assertEquals(2, properties.portReads);
        assertSame(originalProperties, System.getProperties());
    }

    @Test
    public void absentProxyHostSkipsPortLookupForAllKernels() {
        assertDisabledHost(null);
    }

    @Test
    public void emptyProxyHostSkipsPortLookupForAllKernels() {
        assertDisabledHost("");
    }

    private void assertDisabledHost(String host) {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            fixture.properties.proxy(host, "8080");
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            assertEquals("system proxy 关", fixture.proxyText());
            assertEquals(5, fixture.properties.hostReads);
            System.out.println("c55-proxy type=" + type + " host=" + host + " binds=5 portReads=" + fixture.properties.portReads);
            assertEquals("no proxy host means the displayed text does not need a port", 0, fixture.properties.portReads);
            assertSame(originalProperties, System.getProperties());
        }
    }

    @Test
    public void enabledProxyUsesLatestHostAndPortIncludingAbsentAndEmptyPorts() {
        Fixture fixture = new Fixture();
        String[] hosts = {"proxy-a.invalid", "proxy-b.invalid", "proxy-b.invalid", "proxy-c.invalid", "proxy-c.invalid"};
        String[] ports = {"8080", "3128", null, "", "0"};
        String[] expected = {"system proxy proxy-a.invalid:8080", "system proxy proxy-b.invalid:3128",
                "system proxy proxy-b.invalid", "system proxy proxy-c.invalid", "system proxy proxy-c.invalid:0"};
        for (int i = 0; i < hosts.length; i++) {
            fixture.properties.proxy(hosts[i], ports[i]);
            fixture.bind(fixture.player);
            assertEquals(expected[i], fixture.proxyText());
        }
        assertEquals(5, fixture.properties.hostReads);
        assertEquals(5, fixture.properties.portReads);
    }

    @Test
    public void enablingAndDisablingProxyDoesNotCacheHostOrPort() {
        Fixture fixture = new Fixture();
        String[] hosts = {null, "proxy.invalid", null, "", "new-proxy.invalid"};
        String[] ports = {"8080", "8081", "3128", "3129", "3130"};
        String[] expected = {"system proxy 关", "system proxy proxy.invalid:8081", "system proxy 关",
                "system proxy 关", "system proxy new-proxy.invalid:3130"};
        for (int i = 0; i < hosts.length; i++) {
            fixture.properties.proxy(hosts[i], ports[i]);
            fixture.bind(fixture.player);
            assertEquals(expected[i], fixture.proxyText());
        }
        assertEquals(5, fixture.properties.hostReads);
        assertEquals(2, fixture.properties.portReads);
    }

    @Test
    public void whitespaceHostAndPortKeepExistingNonEmptySemantics() {
        Fixture fixture = new Fixture();
        fixture.properties.proxy(" ", " ");
        fixture.bind(fixture.player);
        assertEquals("system proxy  : ", fixture.proxyText());
        fixture.properties.proxy("proxy.invalid", " ");
        fixture.bind(fixture.player);
        assertEquals("system proxy proxy.invalid: ", fixture.proxyText());
        assertEquals(2, fixture.properties.hostReads);
        assertEquals(2, fixture.properties.portReads);
    }

    @Test
    public void hiddenPanelDefersPropertyQueriesAndRestoresLatestProxy() {
        Fixture fixture = new Fixture();
        fixture.properties.proxy("old-proxy.invalid", "8080");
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
        assertEquals(0, fixture.properties.hostReads);
        assertEquals(0, fixture.properties.portReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.properties.proxy("new-proxy.invalid", "3128");
        fixture.bind(fixture.player);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals("system proxy new-proxy.invalid:3128", fixture.proxyText());
        assertEquals(1, fixture.properties.hostReads);
        assertEquals(1, fixture.properties.portReads);
        fixture.properties.proxy(null, "9999");
        fixture.bind(fixture.player);
        assertEquals("system proxy 关", fixture.proxyText());
        assertEquals(2, fixture.properties.hostReads);
        assertEquals(1, fixture.properties.portReads);
        assertSame(originalProperties, System.getProperties());
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerShadow source = Shadow.extract(player);
        final PlayerOsdController controller;
        final TextView main;
        final TextView extra;
        final CountingProperties properties = new CountingProperties(System.getProperties());
        final View panel;

        Fixture() {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            main = root.findViewById(R.id.osdDiagnostics);
            extra = root.findViewById(R.id.osdDiagnosticsExtra);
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
            Properties original = System.getProperties();
            try {
                System.setProperties(properties);
                ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                        ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
            } finally {
                System.setProperties(original);
            }
        }

        String row(String label) {
            String prefix = label + "  ";
            for (String line : extra.getText().toString().split("\n")) {
                if (line.startsWith(prefix)) return line.substring(prefix.length());
            }
            fail("missing diagnostic row: " + label);
            return "";
        }

        String proxyText() {
            String environment = row("网络环境");
            int start = environment.indexOf("system proxy ");
            int end = environment.indexOf(" / app proxy ", start);
            assertTrue(environment, start >= 0 && end > start);
            return environment.substring(start, end);
        }
    }

    private static final class CountingProperties extends Properties {
        int hostReads;
        int portReads;

        CountingProperties(Properties original) {
            putAll(original);
        }

        void proxy(String host, String port) {
            if (host == null) remove("http.proxyHost");
            else setProperty("http.proxyHost", host);
            if (port == null) remove("http.proxyPort");
            else setProperty("http.proxyPort", port);
        }

        @Override
        public String getProperty(String key) {
            if ("http.proxyHost".equals(key)) hostReads++;
            if ("http.proxyPort".equals(key)) portReads++;
            return super.getProperty(key);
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
