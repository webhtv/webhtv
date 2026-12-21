package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;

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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdPlaybackStateTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdPlaybackStateTest {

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
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
    }

    @Test
    public void fiveExoRefreshesWithUnselectedAudioReadPlaybackStateOnceEach() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        assertTrue(fixture.row("播放").startsWith("就绪(READY) / "));
        assertEquals("AAC 2ch 48kHz / 支持 / 未选中", fixture.row("音频"));
        assertEquals("已发现音轨但未选中，可能无声", fixture.row("结论"));
        System.out.println("c51-playback binds=5 reads=" + fixture.source.stateReads);
        assertEquals("playback text and unselected-audio verdict share one current state", 5, fixture.source.stateReads);
    }

    @Test
    public void everyRefreshUsesNewStateAndOnlyReadyWarnsAboutUnselectedAudio() {
        Fixture fixture = new Fixture();
        int[] states = {Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED, Player.STATE_READY};
        String[] labels = {"空闲(IDLE)", "缓冲中(BUFFERING)", "就绪(READY)", "结束(ENDED)", "就绪(READY)"};
        String[] verdicts = {"正在等待音频轨信息", "正在等待音频轨信息", "已发现音轨但未选中，可能无声", "正在等待音频轨信息", "已发现音轨但未选中，可能无声"};
        for (int i = 0; i < states.length; i++) {
            fixture.source.state = states[i];
            fixture.bind(fixture.player);
            assertTrue(fixture.row("播放"), fixture.row("播放").startsWith(labels[i] + " / "));
            assertEquals(verdicts[i], fixture.row("结论"));
        }
        assertEquals(5, fixture.source.stateReads);
    }

    @Test
    public void selectedMissingAndSnapshotAudioKeepTheirExistingConditions() {
        Fixture fixture = new Fixture();
        fixture.source.tracks = audioTracks(C.FORMAT_HANDLED, true);
        fixture.bind(fixture.player);
        assertEquals("AAC 2ch 48kHz / 支持 / 已选中", fixture.row("音频"));
        assertEquals("正在等待音频轨信息", fixture.row("结论"));
        fixture.source.tracks = Tracks.EMPTY;
        fixture.bind(fixture.player);
        assertEquals("未发现音轨", fixture.row("音频"));
        assertEquals("正常", fixture.row("结论"));
        fixture.source.tracks = audioTracks(C.FORMAT_HANDLED, false);
        setSnapshot(audioFormat(), "");
        fixture.bind(fixture.player);
        assertEquals("音频输出状态待确认", fixture.row("结论"));
        setSnapshot(null, "");
        fixture.bind(fixture.player);
        assertEquals("已发现音轨但未选中，可能无声", fixture.row("结论"));
        assertEquals(4, fixture.source.stateReads);
    }

    @Test
    public void nonExoKernelsKeepAudioVerdictWithoutExtraStateRead() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            assertTrue(fixture.row("播放").startsWith("就绪(READY) / "));
            assertEquals("音频输出状态待确认", fixture.row("结论"));
            assertEquals(5, fixture.source.stateReads);
        }
    }

    @Test
    public void audioFailurePlayerErrorAndUnsupportedTrackRetainPriority() {
        Fixture fixture = new Fixture();
        fixture.source.audio = new AudioPlaybackDiagnostics.Snapshot(null, null,
                AudioPlaybackDiagnostics.DecodeMode.UNKNOWN, "", AudioPlaybackDiagnostics.OutputMode.UNKNOWN,
                0, 0, false, "decoder-runtime", null, AudioPlaybackDiagnostics.RuntimeState.FAILED,
                AudioPlaybackDiagnostics.FailureReason.DECODER_RUNTIME);
        setSnapshot(null, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED");
        fixture.bind(fixture.player);
        assertEquals("音频链路失败，先看音频和错误行", fixture.row("结论"));
        fixture.source.audio = AudioPlaybackDiagnostics.Snapshot.empty();
        fixture.bind(fixture.player);
        assertEquals("播放器报错，先看错误行", fixture.row("结论"));
        setSnapshot(null, "");
        fixture.source.tracks = audioTracks(C.FORMAT_UNSUPPORTED_SUBTYPE, false);
        fixture.bind(fixture.player);
        assertEquals("音频轨不支持：AAC 2ch 48kHz / 不支持: NO_UNSUPPORTED_SUBTYPE", fixture.row("结论"));
        fixture.source.tracks = audioTracks(C.FORMAT_HANDLED, false);
        fixture.bind(fixture.player);
        assertEquals("已发现音轨但未选中，可能无声", fixture.row("结论"));
        assertEquals(4, fixture.source.stateReads);
    }

    @Test
    public void playbackStateIsStillReadBeforeLoading() {
        Fixture fixture = new Fixture();
        fixture.source.loading = true;
        fixture.bind(fixture.player);
        assertTrue(fixture.row("播放").startsWith("就绪(READY) / 正在加载 / "));
        assertEquals("已发现音轨但未选中，可能无声", fixture.row("结论"));
        assertEquals(List.of("state", "loading"), fixture.source.readOrder);
    }

    @Test
    public void hiddenOrMissingPlayerDefersStateReadAndRestoresLatestState() {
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
        assertEquals(0, fixture.source.stateReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.state = Player.STATE_BUFFERING;
        fixture.bind(fixture.player);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertTrue(fixture.row("播放").startsWith("缓冲中(BUFFERING) / "));
        assertEquals("正在等待音频轨信息", fixture.row("结论"));
        assertEquals(1, fixture.source.stateReads);
    }

    private static Format audioFormat() {
        return new Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setChannelCount(2).setSampleRate(48_000).build();
    }

    private static Tracks audioTracks(int support, boolean selected) {
        return new Tracks(List.of(new Tracks.Group(new TrackGroup(audioFormat()), false,
                new int[]{support}, new boolean[]{selected})));
    }

    private static void setSnapshot(Format audio, String error) {
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot",
                new PlaybackAnalyticsListener.Snapshot("", "", null, "", audio,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, false, error, "", null, "", "", false, ""));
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

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.EXO;
        int state = Player.STATE_READY;
        int stateReads;
        boolean loading;
        final List<String> readOrder = new java.util.ArrayList<>();
        Tracks tracks = audioTracks(C.FORMAT_HANDLED, false);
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
        protected String getUrl() { return "https://example.invalid/movie.mkv"; }

        @Implementation
        protected int getPlaybackState() {
            stateReads++;
            readOrder.add("state");
            return state;
        }

        @Implementation
        protected boolean isLoading() {
            readOrder.add("loading");
            return loading;
        }

        @Implementation
        protected Tracks getCurrentTracks() { return tracks; }

        @Implementation
        protected AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() { return audio; }

        @Implementation
        protected PlayerEngine.VideoPlaybackDetails getVideoPlaybackDetails() {
            return PlayerEngine.VideoPlaybackDetails.empty();
        }
    }
}
