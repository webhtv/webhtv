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
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.setting.PreloadSetting;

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
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdLoadingStateTest.PlayerShadow.class,
        PlayerOsdLoadingStateTest.ProfileObserver.class,
        PlayerOsdLoadingStateTest.PreloadObserver.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdLoadingStateTest {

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
        KernelReadLog.reset();
    }

    @After
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
        KernelReadLog.reset();
    }

    @Test
    public void fiveRemoteRefreshesShareLoadingStateForEveryKernel() {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            for (boolean loading : new boolean[]{false, true}) {
                Fixture fixture = new Fixture();
                fixture.source.type = type;
                fixture.source.loading = loading;
                for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
                fixture.assertLoading(loading);
                assertEquals(loading ? "缓冲偏少，可能是网络或源响应慢" : "正常", fixture.row("结论"));
                assertEquals(loading ? 5 : 0, fixture.source.nativeReads);
                System.out.println("c50-loading type=" + type + " loading=" + loading + " binds=5 reads=" + fixture.source.loadingReads);
                assertEquals("playback text and buffer verdict use one current loading state", 5, fixture.source.loadingReads);
            }
        }
    }

    @Test
    public void loadingTransitionsAndNewNativeBufferValuesStayFresh() {
        Fixture fixture = new Fixture();
        boolean[] states = {false, true, false, true};
        long[] buffers = {2_999, 2_999, 2_999, 3_000};
        String[] verdicts = {"正常", "缓冲偏少，可能是网络或源响应慢", "正常", "正常"};
        for (int i = 0; i < states.length; i++) {
            fixture.source.loading = states[i];
            fixture.source.nativeBufferMs = buffers[i];
            fixture.bind(fixture.player);
            fixture.assertLoading(states[i]);
            assertEquals(verdicts[i], fixture.row("结论"));
        }
        assertEquals(4, fixture.source.loadingReads);
        assertEquals(2, fixture.source.nativeReads);
    }

    @Test
    public void bufferVerdictKeepsRawDurationAndStrictThreeSecondBoundary() {
        Fixture fixture = new Fixture();
        fixture.source.loading = true;
        fixture.source.effectiveBufferMs = 60_000;
        long[] buffers = {0, 2_999, 3_000, 3_001};
        String[] verdicts = {"缓冲偏少，可能是网络或源响应慢", "缓冲偏少，可能是网络或源响应慢", "正常", "正常"};
        for (int i = 0; i < buffers.length; i++) {
            fixture.source.nativeBufferMs = buffers[i];
            fixture.bind(fixture.player);
            fixture.assertLoading(true);
            assertEquals(verdicts[i], fixture.row("结论"));
        }
        assertEquals(4, fixture.source.loadingReads);
        assertEquals(4, fixture.source.nativeReads);
        assertEquals(4, fixture.source.effectiveReads);
    }

    @Test
    public void localPlaybackStillSkipsTheNetworkBufferVerdict() {
        Fixture fixture = new Fixture();
        fixture.source.url = "file:///storage/movie.mkv";
        fixture.source.loading = true;
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        fixture.assertLoading(true);
        assertEquals("正常", fixture.row("结论"));
        assertEquals(5, fixture.source.loadingReads);
        assertEquals(0, fixture.source.nativeReads);
    }

    @Test
    public void audioFailureKeepsPriorityAndDoesNotReadRawBuffer() {
        Fixture fixture = new Fixture();
        fixture.source.loading = true;
        fixture.source.audio = new AudioPlaybackDiagnostics.Snapshot(null, null,
                AudioPlaybackDiagnostics.DecodeMode.UNKNOWN, "", AudioPlaybackDiagnostics.OutputMode.UNKNOWN,
                0, 0, false, "decoder-runtime", null, AudioPlaybackDiagnostics.RuntimeState.FAILED,
                AudioPlaybackDiagnostics.FailureReason.DECODER_RUNTIME);
        fixture.bind(fixture.player);
        fixture.assertLoading(true);
        assertEquals("音频链路失败，先看音频和错误行", fixture.row("结论"));
        assertEquals(1, fixture.source.loadingReads);
        assertEquals(0, fixture.source.nativeReads);
        fixture.source.audio = AudioPlaybackDiagnostics.Snapshot.empty();
        fixture.bind(fixture.player);
        assertEquals("缓冲偏少，可能是网络或源响应慢", fixture.row("结论"));
        assertEquals(2, fixture.source.loadingReads);
        assertEquals(1, fixture.source.nativeReads);
    }

    @Test
    public void hiddenOrMissingPlayerDoesNotReadLoadingUntilRestored() {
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
        assertEquals(0, fixture.source.loadingReads);
        assertEquals(0, fixture.source.nativeReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.loading = true;
        fixture.bind(fixture.player);
        fixture.assertLoading(true);
        assertEquals("缓冲偏少，可能是网络或源响应慢", fixture.row("结论"));
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.source.loadingReads);
        assertEquals(1, fixture.source.nativeReads);
    }

    @Test
    public void fiveBindingsShareOneCurrentKernelForProfileAndPreload() {
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            KernelReadLog.reset();
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            assertEquals(List.of(type, type, type, type, type), KernelReadLog.profileKernels);
            assertEquals(List.of(type, type, type, type, type), KernelReadLog.preloadKernels);
            assertEquals(View.VISIBLE, fixture.panel.getVisibility());
            System.out.println("c62-kernel type=" + type + " binds=5 reads=" + fixture.source.typeReads);
            assertEquals("both configuration consumers share one kernel read per refresh", 5, fixture.source.typeReads);
        }
    }

    @Test
    public void eachRefreshPassesChangedKernelToBothRealSettingsReaders() {
        Fixture fixture = new Fixture();
        int[] types = {PlayerSetting.EXO, PlayerSetting.MPV, PlayerSetting.IJK, PlayerSetting.SYSTEM, PlayerSetting.EXO};
        for (int type : types) {
            fixture.source.type = type;
            fixture.bind(fixture.player);
        }
        List<Integer> expected = List.of(PlayerSetting.EXO, PlayerSetting.MPV, PlayerSetting.IJK,
                PlayerSetting.SYSTEM, PlayerSetting.EXO);
        assertEquals(expected, KernelReadLog.profileKernels);
        assertEquals(expected, KernelReadLog.preloadKernels);
        assertEquals(5, fixture.source.typeReads);
    }

    @Test
    public void kernelLookupStaysBeforeProfileAndPreloadDoesNotReadItAgain() {
        Fixture fixture = new Fixture();
        fixture.bind(fixture.player);
        assertEquals(List.of("kernel", "profile:3", "preload:3"), KernelReadLog.order);
    }

    @Test
    public void hiddenOrMissingPlayerDefersKernelAndRestoresLatestType() {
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
        assertEquals(0, fixture.source.typeReads);
        assertEquals(List.of(), KernelReadLog.profileKernels);
        assertEquals(List.of(), KernelReadLog.preloadKernels);
        fixture.source.type = PlayerSetting.IJK;
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.bind(fixture.player);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(List.of(PlayerSetting.IJK), KernelReadLog.profileKernels);
        assertEquals(List.of(PlayerSetting.IJK), KernelReadLog.preloadKernels);
        assertEquals(1, fixture.source.typeReads);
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

        void assertLoading(boolean expected) {
            String playback = row("播放");
            assertTrue(playback, playback.startsWith("就绪(READY) / "));
            if (expected) assertTrue(playback, playback.startsWith("就绪(READY) / 正在加载 / "));
            else assertFalse(playback, playback.contains("正在加载"));
        }
    }

    private static final class KernelReadLog {
        static final List<Integer> profileKernels = new ArrayList<>();
        static final List<Integer> preloadKernels = new ArrayList<>();
        static final List<String> order = new ArrayList<>();

        static void reset() {
            profileKernels.clear();
            preloadKernels.clear();
            order.clear();
        }
    }

    @Implements(PlaybackPerformanceSetting.class)
    public static class ProfileObserver {
        @Implementation
        protected static String getProfileName(int kernel) {
            KernelReadLog.profileKernels.add(kernel);
            KernelReadLog.order.add("profile:" + kernel);
            return Shadow.directlyOn(PlaybackPerformanceSetting.class, "getProfileName",
                    ReflectionHelpers.ClassParameter.from(int.class, kernel));
        }
    }

    @Implements(PreloadSetting.class)
    public static class PreloadObserver {
        @Implementation
        protected static boolean isPreload(int kernel) {
            KernelReadLog.preloadKernels.add(kernel);
            KernelReadLog.order.add("preload:" + kernel);
            return Shadow.directlyOn(PreloadSetting.class, "isPreload",
                    ReflectionHelpers.ClassParameter.from(int.class, kernel));
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.MPV;
        int typeReads;
        String url = "https://example.invalid/movie.mkv";
        boolean loading;
        long nativeBufferMs = 2_999;
        long effectiveBufferMs;
        int loadingReads;
        int nativeReads;
        int effectiveReads;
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
        protected int getPlayerType() {
            typeReads++;
            KernelReadLog.order.add("kernel");
            return type;
        }

        @Implementation
        protected String getUrl() { return url; }

        @Implementation
        protected int getPlaybackState() { return androidx.media3.common.Player.STATE_READY; }

        @Implementation
        protected boolean isLoading() { loadingReads++; return loading; }

        @Implementation
        protected long getNativeBufferedDuration() { nativeReads++; return nativeBufferMs; }

        @Implementation
        protected long getBufferedDuration() { effectiveReads++; return effectiveBufferMs; }

        @Implementation
        protected AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() { return audio; }

        @Implementation
        protected PlayerEngine.VideoPlaybackDetails getVideoPlaybackDetails() {
            return PlayerEngine.VideoPlaybackDetails.empty();
        }
    }
}
