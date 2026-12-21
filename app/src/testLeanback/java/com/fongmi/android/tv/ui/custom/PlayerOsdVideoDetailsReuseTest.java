package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.Format;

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
import java.util.List;
import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;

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
    private PlaybackAnalyticsListener.Snapshot originalSnapshot;

    @Before
    public void enableDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        originalLocale = Locale.getDefault();
        originalSnapshot = PlaybackAnalyticsListener.getSnapshot();
        PlayerSetting.putOsdDiagnostics(true);
        Locale.setDefault(Locale.US);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", PlaybackAnalyticsListener.Snapshot.empty());
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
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

    @Test
    public void invalidWidthSkipsUnusedHeightForEveryKernel() {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            for (int width : new int[]{0, -1}) {
                Fixture fixture = new Fixture();
                fixture.source.type = type;
                fixture.source.width = width;
                fixture.source.height = 1080;
                for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
                fixture.assertSize("-");
                assertEquals(5, fixture.source.widthReads);
                System.out.println("c57-size type=" + type + " width=" + width + " binds=5 heightReads=" + fixture.source.heightReads);
                assertEquals("invalid width cannot produce a resolution even with a valid height", 0, fixture.source.heightReads);
            }
        }
    }

    @Test
    public void declaredDimensionsKeepPriorityAndOnlyMissingDimensionsUsePlayer() {
        int[][] values = {
                {1920, 1080, 320, 240}, {1920, -1, 0, 720}, {-1, 1080, 1280, 0},
                {0, 0, 640, 360}, {-1, -1, 0, 720}, {1920, -1, 0, -1}, {0, 1080, -1, 720}
        };
        String[] expected = {"1920x1080", "1920x720", "1280x1080", "640x360", "-", "-", "-"};
        int[] widthReads = {0, 0, 1, 1, 1, 0, 1};
        int[] heightReads = {0, 1, 0, 1, 0, 1, 0};
        int[] actualHeightReads = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            Fixture fixture = new Fixture();
            fixture.source.video = new Format.Builder().setWidth(values[i][0]).setHeight(values[i][1]).build();
            fixture.source.width = values[i][2];
            fixture.source.height = values[i][3];
            fixture.bind(fixture.player);
            fixture.assertSize(expected[i]);
            assertEquals("width source case " + i, widthReads[i], fixture.source.widthReads);
            actualHeightReads[i] = fixture.source.heightReads;
        }
        assertArrayEquals(heightReads, actualHeightReads);
    }

    @Test
    public void nextRefreshUsesFreshDimensionsAndKeepsWidthBeforeHeight() {
        Fixture fixture = new Fixture();
        int[] widths = {0, 640, 0, 1280, 1280};
        int[] heights = {1080, 360, 720, 0, 720};
        String[] expected = {"-", "640x360", "-", "-", "1280x720"};
        for (int i = 0; i < widths.length; i++) {
            fixture.source.width = widths[i];
            fixture.source.height = heights[i];
            fixture.bind(fixture.player);
            fixture.assertSize(expected[i]);
        }
        assertEquals(5, fixture.source.widthReads);
        assertEquals(3, fixture.source.heightReads);
        assertEquals(List.of("width", "width", "height", "width", "width", "height", "width", "height"),
                fixture.source.sizeReadOrder);
    }

    @Test
    public void hiddenPanelDefersDimensionsAndRestoresCurrentSize() {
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
        assertEquals(0, fixture.source.widthReads);
        assertEquals(0, fixture.source.heightReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.height = 1080;
        fixture.bind(fixture.player);
        fixture.assertSize("-");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        fixture.source.width = 1920;
        fixture.bind(fixture.player);
        fixture.assertSize("1920x1080");
        assertEquals(2, fixture.source.widthReads);
        assertEquals(1, fixture.source.heightReads);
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

        void assertSize(String expected) {
            String text = main.getText().toString();
            for (String line : text.split("\n")) {
                if (!line.startsWith("视频  ")) continue;
                for (String part : line.split(" / ")) {
                    if (!part.startsWith("分辨率 ")) continue;
                    assertEquals("分辨率 " + expected, part);
                    return;
                }
            }
            assertEquals("video size missing", "分辨率 " + expected, text);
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
        Format video;
        int width;
        int height;
        int widthReads;
        int heightReads;
        final List<String> sizeReadOrder = new ArrayList<>();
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
        protected Format getVideoFormat() { return video; }

        @Implementation
        protected int getVideoWidth() {
            widthReads++;
            sizeReadOrder.add("width");
            return width;
        }

        @Implementation
        protected int getVideoHeight() {
            heightReads++;
            sizeReadOrder.add("height");
            return height;
        }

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
