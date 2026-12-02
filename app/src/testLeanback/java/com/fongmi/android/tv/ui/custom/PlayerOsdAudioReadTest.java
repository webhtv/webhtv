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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdAudioReadTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdAudioReadTest {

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
    public void fiveRefreshesPerKernelKeepActualAudioWithoutUnusedPreferenceText() {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertAudio("E-AC-3 5.1 · 硬解 · PCM 5.1 · 48kHz · 768kbps");
            assertEquals(5, fixture.source.runtimeReads);
            System.out.println("c40-audio-reads type=" + type + " binds=5 runtimeReads="
                    + fixture.source.runtimeReads + " preferenceTextReads=" + fixture.source.preferenceTextReads);
            assertEquals("unused configured-passthrough text must not be queried", 0, fixture.source.preferenceTextReads);
        }
    }

    @Test
    public void changedRuntimeAudioStillUpdatesPcmPassthroughAndOffload() {
        Fixture fixture = new Fixture();
        fixture.bind(fixture.player);
        fixture.assertAudio("E-AC-3 5.1 · 硬解 · PCM 5.1 · 48kHz · 768kbps");

        var dts = new AudioPlaybackDiagnostics.Track("DTS-HD MA", 6, 48_000, "", 4_000_000);
        fixture.source.audio = new AudioPlaybackDiagnostics.Snapshot(dts, dts.withCodec("DTS Core"),
                AudioPlaybackDiagnostics.DecodeMode.NONE, "", AudioPlaybackDiagnostics.OutputMode.PASSTHROUGH,
                6, 48_000, false, "dts-hd-core");
        fixture.bind(fixture.player);
        fixture.assertAudio("DTS-HD MA 5.1/降级DTS Core 5.1 · 直通 · 48kHz · 4.0Mbps");

        var aac = new AudioPlaybackDiagnostics.Track("AAC", 2, 48_000, "", 192_000);
        fixture.source.audio = new AudioPlaybackDiagnostics.Snapshot(dts, aac,
                AudioPlaybackDiagnostics.DecodeMode.SOFTWARE, "aac", AudioPlaybackDiagnostics.OutputMode.PCM,
                2, 48_000, false, "same-language-stereo");
        fixture.bind(fixture.player);
        fixture.assertAudio("DTS-HD MA 5.1/降级AAC 2.0 · 软解 · PCM 2.0 · 48kHz · 192kbps");

        var eac3 = new AudioPlaybackDiagnostics.Track("E-AC-3", 6, 48_000, "", 768_000);
        fixture.source.audio = new AudioPlaybackDiagnostics.Snapshot(eac3, eac3,
                AudioPlaybackDiagnostics.DecodeMode.NONE, "", AudioPlaybackDiagnostics.OutputMode.OFFLOAD,
                6, 48_000, false, "");
        fixture.bind(fixture.player);
        fixture.assertAudio("E-AC-3 5.1 · 硬解 · 卸载 · 48kHz · 768kbps");
        assertEquals(4, fixture.source.runtimeReads);
        assertEquals(0, fixture.source.preferenceTextReads);
    }

    @Test
    public void missingRuntimeAudioKeepsTheExistingTrackFallback() {
        Fixture fixture = new Fixture();
        fixture.source.audio = AudioPlaybackDiagnostics.Snapshot.empty();
        fixture.bind(fixture.player);
        fixture.assertAudio("未发现音轨");
        fixture.source.audio = hardwarePcm();
        fixture.bind(fixture.player);
        fixture.assertAudio("E-AC-3 5.1 · 硬解 · PCM 5.1 · 48kHz · 768kbps");
        assertEquals(2, fixture.source.runtimeReads);
        assertEquals(0, fixture.source.preferenceTextReads);
    }

    @Test
    public void hiddenDiagnosticsAndMissingPlayerDoNotReadEitherAudioPath() {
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
        assertEquals(0, fixture.source.runtimeReads);
        assertEquals(0, fixture.source.preferenceTextReads);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        fixture.bind(fixture.player);
        fixture.assertAudio("E-AC-3 5.1 · 硬解 · PCM 5.1 · 48kHz · 768kbps");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.source.runtimeReads);
        assertEquals(0, fixture.source.preferenceTextReads);
    }

    private static AudioPlaybackDiagnostics.Snapshot hardwarePcm() {
        var track = new AudioPlaybackDiagnostics.Track("E-AC-3", 6, 48_000, "", 768_000);
        return new AudioPlaybackDiagnostics.Snapshot(track, track, AudioPlaybackDiagnostics.DecodeMode.HARDWARE,
                "c2.vendor.eac3.decoder", AudioPlaybackDiagnostics.OutputMode.PCM, 6, 48_000, false, "");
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

        void assertAudio(String expected) {
            String text = main.getText().toString();
            for (String line : text.split("\n")) {
                if (line.startsWith("音频  ")) {
                    assertEquals("音频  " + expected, line);
                    return;
                }
            }
            assertEquals("audio row missing", "音频  " + expected, text);
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.EXO;
        int runtimeReads;
        int preferenceTextReads;
        AudioPlaybackDiagnostics.Snapshot audio = hardwarePcm();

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
            runtimeReads++;
            return audio;
        }

        @Implementation
        protected PlayerEngine.VideoPlaybackDetails getVideoPlaybackDetails() {
            return PlayerEngine.VideoPlaybackDetails.empty();
        }

        @Implementation
        protected String getAudioPassThroughText() {
            preferenceTextReads++;
            return "unused preference text";
        }
    }
}
