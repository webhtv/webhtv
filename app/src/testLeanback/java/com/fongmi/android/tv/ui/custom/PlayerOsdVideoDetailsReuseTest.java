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
        PlayerOsdVideoDetailsReuseTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdVideoDetailsReuseTest {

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
    public void fiveMpvRefreshesReadVideoDetailsOnceEach() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        fixture.assertDecoder("MPV mediacodec-copy");
        System.out.println("c41-video-details binds=5 reads=" + fixture.source.detailReads);
        assertEquals("reuse the details already obtained for this refresh", 5, fixture.source.detailReads);
    }

    @Test
    public void nextRefreshReadsNewDetailsRatherThanCachingAcrossRefreshes() {
        Fixture fixture = new Fixture();
        fixture.bind(fixture.player);
        fixture.assertDecoder("MPV mediacodec-copy");
        fixture.source.details = details("mediacodec");
        fixture.bind(fixture.player);
        fixture.assertDecoder("MPV mediacodec");
        fixture.source.details = details("no");
        fixture.bind(fixture.player);
        fixture.assertDecoder("MPV no");
        assertEquals(3, fixture.source.detailReads);
    }

    @Test
    public void emptyHwdecPreservesHardwareAndSoftwareFallbackLabels() {
        Fixture fixture = new Fixture();
        fixture.source.details = PlayerEngine.VideoPlaybackDetails.empty();
        fixture.source.hardDecode = true;
        fixture.bind(fixture.player);
        fixture.assertDecoder("MPV mediacodec");
        fixture.source.hardDecode = false;
        fixture.bind(fixture.player);
        fixture.assertDecoder("MPV ffmpeg");
        assertEquals(2, fixture.source.detailReads);
    }

    @Test
    public void otherKernelsRetainTheirDecoderLabelsAndOneDetailsRead() {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertDecoder(type == PlayerSetting.IJK ? "IJK mediacodec" : "-");
            assertEquals(5, fixture.source.detailReads);
        }
    }

    @Test
    public void hiddenDiagnosticsAndMissingPlayerDoNotReadDetailsUntilRestored() {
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
        assertEquals(0, fixture.source.detailReads);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        fixture.bind(fixture.player);
        fixture.assertDecoder("MPV mediacodec-copy");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.source.detailReads);
    }

    private static PlayerEngine.VideoPlaybackDetails details(String hwdec) {
        return new PlayerEngine.VideoPlaybackDetails("", -1, -1, "", "", hwdec, null, false);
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

        void assertDecoder(String expected) {
            String text = main.getText().toString();
            for (String line : text.split("\n")) {
                if (!line.startsWith("视频  ")) continue;
                for (String part : line.split(" / ")) {
                    if (!part.startsWith("decoder ")) continue;
                    assertEquals("decoder " + expected, part);
                    return;
                }
            }
            assertEquals("video decoder missing", "decoder " + expected, text);
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.MPV;
        boolean hardDecode = true;
        int detailReads;
        PlayerEngine.VideoPlaybackDetails details = details("mediacodec-copy");

        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) { }

        @Implementation
        protected boolean isExo() { return type == PlayerSetting.EXO; }

        @Implementation
        protected boolean isIjk() { return type == PlayerSetting.IJK; }

        @Implementation
        protected boolean isMpv() { return type == PlayerSetting.MPV; }

        @Implementation
        protected boolean isHardDecode() { return hardDecode; }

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
            detailReads++;
            return details;
        }
    }
}
