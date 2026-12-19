package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;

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

import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdTrackSnapshotTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdTrackSnapshotTest {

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
    public void fiveRefreshesPerKernelReadOneTrackSnapshotEach() {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertVideoContains("分辨率 1920x1080");
            assertEquals("AAC 2ch 48kHz / 支持 / 已选中", fixture.row("音频"));
            System.out.println("c42-track-snapshot type=" + type + " binds=5 reads=" + fixture.source.trackReads);
            assertEquals("audio and video analysis must share this refresh's Tracks", 5, fixture.source.trackReads);
        }
    }

    @Test
    public void nextRefreshUsesNewVideoAndAudioTracks() {
        Fixture fixture = new Fixture();
        fixture.bind(fixture.player);
        fixture.assertVideoContains("分辨率 1920x1080");
        assertEquals("AAC 2ch 48kHz / 支持 / 已选中", fixture.row("音频"));
        fixture.source.tracks = new Tracks(List.of(
                group(video(1280, 720), C.FORMAT_HANDLED, true),
                group(audio(MimeTypes.AUDIO_AC3, 6), C.FORMAT_HANDLED, true)));
        fixture.bind(fixture.player);
        fixture.assertVideoContains("分辨率 1280x720");
        assertEquals("AC3 6ch 48kHz / 支持 / 已选中", fixture.row("音频"));
        assertEquals(2, fixture.source.trackReads);
    }

    @Test
    public void nullAndEmptySnapshotsRetainFallbackAndRecover() {
        Fixture fixture = new Fixture();
        for (Tracks tracks : new Tracks[]{null, Tracks.EMPTY}) {
            fixture.source.tracks = tracks;
            fixture.bind(fixture.player);
            fixture.assertVideoContains("分辨率 -");
            assertEquals("未发现音轨", fixture.row("音频"));
        }
        fixture.source.tracks = standardTracks();
        fixture.bind(fixture.player);
        fixture.assertVideoContains("分辨率 1920x1080");
        assertEquals("AAC 2ch 48kHz / 支持 / 已选中", fixture.row("音频"));
        assertEquals(3, fixture.source.trackReads);
    }

    @Test
    public void selectedTracksStillTakePriorityOverHandledAlternatives() {
        Fixture fixture = new Fixture();
        fixture.source.tracks = new Tracks(List.of(
                group(video(640, 360), C.FORMAT_HANDLED, false),
                group(video(1920, 1080), C.FORMAT_EXCEEDS_CAPABILITIES, true),
                group(audio(MimeTypes.AUDIO_AAC, 2), C.FORMAT_HANDLED, false),
                group(audio(MimeTypes.AUDIO_AC3, 6), C.FORMAT_UNSUPPORTED_SUBTYPE, true)));
        fixture.bind(fixture.player);
        fixture.assertVideoContains("分辨率 1920x1080");
        fixture.assertVideoContains("超出设备声明能力: EXCEEDS_CAPABILITIES，不应判定为可硬解");
        fixture.assertVideoContains("视频轨 1/2 支持");
        assertEquals("AC3 6ch 48kHz / 不支持: NO_UNSUPPORTED_SUBTYPE / 音轨 1/2 支持 / 已选中", fixture.row("音频"));
        assertEquals("音频轨不支持：AC3 6ch 48kHz / 不支持: NO_UNSUPPORTED_SUBTYPE", fixture.row("结论"));
    }

    @Test
    public void unselectedTracksKeepHandledThenExceedsThenUnsupportedPriority() {
        Fixture fixture = new Fixture();
        fixture.source.tracks = new Tracks(List.of(
                group(video(640, 360), C.FORMAT_UNSUPPORTED_TYPE, false),
                group(video(1280, 720), C.FORMAT_EXCEEDS_CAPABILITIES, false),
                group(video(1920, 1080), C.FORMAT_HANDLED, false),
                group(audio(MimeTypes.AUDIO_AC3, 6), C.FORMAT_UNSUPPORTED_TYPE, false),
                group(audio(MimeTypes.AUDIO_AAC, 2), C.FORMAT_HANDLED, false)));
        fixture.bind(fixture.player);
        fixture.assertVideoContains("分辨率 1920x1080");
        fixture.assertVideoContains("视频轨 1/3 支持");
        assertEquals("AAC 2ch 48kHz / 支持 / 音轨 1/2 支持 / 未选中", fixture.row("音频"));

        fixture.source.tracks = new Tracks(List.of(
                group(video(640, 360), C.FORMAT_UNSUPPORTED_TYPE, false),
                group(video(1280, 720), C.FORMAT_EXCEEDS_CAPABILITIES, false)));
        fixture.bind(fixture.player);
        fixture.assertVideoContains("分辨率 1280x720");
        assertEquals("视频轨无可用解码器：超出设备声明能力: EXCEEDS_CAPABILITIES，不应判定为可硬解，请切软解或更换资源", fixture.row("结论"));

        fixture.source.tracks = new Tracks(List.of(group(video(640, 360), C.FORMAT_UNSUPPORTED_DRM, false)));
        fixture.bind(fixture.player);
        fixture.assertVideoContains("分辨率 640x360");
        assertEquals("视频轨不支持: NO_UNSUPPORTED_DRM，加密轨请更换资源", fixture.row("结论"));
    }

    @Test
    public void hiddenOrMissingPlayerDoesNotReadTracksUntilRestored() {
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
        assertEquals(0, fixture.source.trackReads);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        fixture.bind(fixture.player);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals("AAC 2ch 48kHz / 支持 / 已选中", fixture.row("音频"));
        assertEquals(1, fixture.source.trackReads);
    }

    private static Tracks standardTracks() {
        return new Tracks(List.of(group(video(1920, 1080), C.FORMAT_HANDLED, true),
                group(audio(MimeTypes.AUDIO_AAC, 2), C.FORMAT_HANDLED, true)));
    }

    private static Format video(int width, int height) {
        return new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
                .setCodecs("avc1.640028").setWidth(width).setHeight(height).build();
    }

    private static Format audio(String mime, int channels) {
        return new Format.Builder().setSampleMimeType(mime).setChannelCount(channels).setSampleRate(48_000).build();
    }

    private static Tracks.Group group(Format format, int support, boolean selected) {
        return new Tracks.Group(new TrackGroup(format), false, new int[]{support}, new boolean[]{selected});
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

        void assertVideoContains(String text) {
            assertTrue(row("视频"), row("视频").contains(text));
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.MPV;
        int trackReads;
        Tracks tracks = standardTracks();

        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) { }

        @Implementation
        protected boolean isExo() { return type == PlayerSetting.EXO; }

        @Implementation
        protected boolean isIjk() { return type == PlayerSetting.IJK; }

        @Implementation
        protected boolean isMpv() { return type == PlayerSetting.MPV; }

        @Implementation
        protected boolean isHardDecode() { return true; }

        @Implementation
        protected int getPlayerType() { return type; }

        @Implementation
        protected String getUrl() { return "file:///storage/movie.mkv"; }

        @Implementation
        protected int getPlaybackState() { return androidx.media3.common.Player.STATE_READY; }

        @Implementation
        protected Tracks getCurrentTracks() {
            trackReads++;
            return tracks;
        }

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
