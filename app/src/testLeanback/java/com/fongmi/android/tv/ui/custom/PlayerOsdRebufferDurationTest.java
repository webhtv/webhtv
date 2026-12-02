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
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdRebufferDurationTest.PlayerShadow.class,
        PlayerOsdRebufferDurationTest.SnapshotObserver.class,
        PlayerOsdRebufferDurationTest.EmptySnapshotObserver.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdRebufferDurationTest {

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
        EmptySnapshotObserver.calls = 0;
    }

    @After
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", originalSnapshot);
        EmptySnapshotObserver.calls = 0;
    }

    @Test
    public void zeroRebuffersSkipDurationForEveryNonExoKernel() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertRebuffer("0 次");
            assertEquals(5, fixture.source.countReads);
            System.out.println("c45-rebuffer type=" + type + " binds=5 countReads="
                    + fixture.source.countReads + " totalReads=" + fixture.source.totalReads);
            assertEquals("zero-count text does not consume the duration", 0, fixture.source.totalReads);
        }
    }

    @Test
    public void positiveCountsKeepReadingTheLatestDurationAndFormatting() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            fixture.source.count = 2;
            long[] totals = {1_000, 2_500, 12_000};
            String[] displays = {"2 次 / 1.0 s", "2 次 / 2.5 s", "2 次 / 12.0 s"};
            for (int i = 0; i < totals.length; i++) {
                fixture.source.totalMs = totals[i];
                fixture.bind(fixture.player);
                fixture.assertRebuffer(displays[i]);
            }
            assertEquals(3, fixture.source.countReads);
            assertEquals(3, fixture.source.totalReads);
        }
    }

    @Test
    public void countTransitionsDoNotCacheOrReadUnusedDurations() {
        Fixture fixture = new Fixture();
        int[] counts = {0, 1, 2, 0, -1, Integer.MIN_VALUE, 3};
        String[] displays = {"0 次", "1 次 / 2.0 s", "2 次 / 3.0 s", "0 次", "0 次", "0 次", "3 次 / 7.0 s"};
        for (int i = 0; i < counts.length; i++) {
            fixture.source.count = counts[i];
            fixture.source.totalMs = (i + 1) * 1_000L;
            fixture.bind(fixture.player);
            fixture.assertRebuffer(displays[i]);
        }
        assertEquals(counts.length, fixture.source.countReads);
        assertEquals(3, fixture.source.totalReads);
    }

    @Test
    public void nonpositiveDurationsKeepTheirExistingPositiveCountDisplay() {
        Fixture fixture = new Fixture();
        fixture.source.count = 1;
        for (long total : new long[]{0, -1, Long.MIN_VALUE}) {
            fixture.source.totalMs = total;
            fixture.bind(fixture.player);
            fixture.assertRebuffer("1 次 / ");
        }
        assertEquals(3, fixture.source.countReads);
        assertEquals(3, fixture.source.totalReads);
    }

    @Test
    public void exoStillUsesItsAnalyticsSnapshotInsteadOfNativeCounters() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.EXO;
        fixture.source.count = 99;
        fixture.source.totalMs = 123_000;
        setSnapshot(0, 900);
        fixture.bind(fixture.player);
        fixture.assertRebuffer("0 次");
        setSnapshot(2, 4_500);
        fixture.bind(fixture.player);
        fixture.assertRebuffer("2 次 / 4.5 s");
        setSnapshot(3, 8_000);
        fixture.bind(fixture.player);
        fixture.assertRebuffer("3 次 / 8.0 s");
        assertEquals(0, fixture.source.countReads);
        assertEquals(0, fixture.source.totalReads);
    }

    @Test
    public void hiddenOrMissingPlayerReadsNothingAndRestoresFreshPositiveDuration() {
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
        assertEquals(0, fixture.source.countReads);
        assertEquals(0, fixture.source.totalReads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.count = 1;
        fixture.source.totalMs = 3_500;
        fixture.bind(fixture.player);
        fixture.assertRebuffer("1 次 / 3.5 s");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.source.countReads);
        assertEquals(1, fixture.source.totalReads);
    }

    @Test
    public void emptyFactoryObserverStillConstructsRealIndependentEmptyRecords() {
        EmptySnapshotObserver.calls = 0;
        PlaybackAnalyticsListener.Snapshot first = PlaybackAnalyticsListener.Snapshot.empty();
        PlaybackAnalyticsListener.Snapshot second = PlaybackAnalyticsListener.Snapshot.empty();
        assertEmptySnapshot(first);
        assertEmptySnapshot(second);
        assertNotSame(first, second);
        assertEquals(2, EmptySnapshotObserver.calls);
    }

    @Test
    public void fiveNonExoRefreshesReuseEmptySnapshotWithoutCallingFactoryAgain() {
        for (int type : new int[]{PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            EmptySnapshotObserver.calls = 0;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            fixture.assertRebuffer("0 次");
            assertEquals(5, fixture.source.countReads);
            assertEquals(0, fixture.source.totalReads);
            assertEquals(5, fixture.observer.snapshots.size());
            for (PlaybackAnalyticsListener.Snapshot captured : fixture.observer.snapshots) assertEmptySnapshot(captured);
            System.out.println("c61-empty-snapshot type=" + type + " binds=5 factoryCalls=" + EmptySnapshotObserver.calls);
            assertEquals("an immutable empty diagnostics sentinel needs no per-refresh allocation", 0, EmptySnapshotObserver.calls);
            for (PlaybackAnalyticsListener.Snapshot captured : fixture.observer.snapshots) {
                assertSame(fixture.observer.snapshots.get(0), captured);
            }
        }
    }

    @Test
    public void separateControllersShareOnlyTheImmutableEmptySentinel() {
        Fixture first = new Fixture();
        Fixture second = new Fixture();
        first.source.type = PlayerSetting.MPV;
        second.source.type = PlayerSetting.IJK;
        first.source.count = 1;
        first.source.totalMs = 3_500;
        second.source.count = 2;
        second.source.totalMs = 8_000;
        EmptySnapshotObserver.calls = 0;
        first.bind(first.player);
        second.bind(second.player);
        first.assertRebuffer("1 次 / 3.5 s");
        second.assertRebuffer("2 次 / 8.0 s");
        assertEmptySnapshot(first.observer.snapshots.get(0));
        assertEmptySnapshot(second.observer.snapshots.get(0));
        assertEquals(0, EmptySnapshotObserver.calls);
        assertSame(first.observer.snapshots.get(0), second.observer.snapshots.get(0));
    }

    @Test
    public void switchingKernelsKeepsLiveExoAndNativeDataSeparate() {
        Fixture fixture = new Fixture();
        PlaybackAnalyticsListener.Snapshot error = new PlaybackAnalyticsListener.Snapshot("", "", null, "", null,
                0, 0, 0, 0, 0, 0, 2, 4_500, 0, false,
                "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", "", null, "", "", false, "");
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", error);
        fixture.source.type = PlayerSetting.EXO;
        EmptySnapshotObserver.calls = 0;
        fixture.bind(fixture.player);
        fixture.assertRebuffer("2 次 / 4.5 s");
        assertSame(error, fixture.observer.snapshots.get(0));
        assertEquals("播放器报错，先看错误行", fixture.row("结论"));
        fixture.source.type = PlayerSetting.MPV;
        fixture.source.count = 3;
        fixture.source.totalMs = 8_000;
        fixture.bind(fixture.player);
        fixture.assertRebuffer("3 次 / 8.0 s");
        assertEmptySnapshot(fixture.observer.snapshots.get(1));
        assertFalse(fixture.main.getText().toString().contains("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED"));
        assertEquals("正常", fixture.row("结论"));
        fixture.source.type = PlayerSetting.EXO;
        setSnapshot(4, 6_000);
        PlaybackAnalyticsListener.Snapshot changed = PlaybackAnalyticsListener.getSnapshot();
        fixture.bind(fixture.player);
        fixture.assertRebuffer("4 次 / 6.0 s");
        assertSame(changed, fixture.observer.snapshots.get(2));
        fixture.source.type = PlayerSetting.IJK;
        fixture.source.count = 5;
        fixture.source.totalMs = 9_500;
        fixture.bind(fixture.player);
        fixture.assertRebuffer("5 次 / 9.5 s");
        assertEmptySnapshot(fixture.observer.snapshots.get(3));
        assertEquals(2, fixture.source.countReads);
        assertEquals(2, fixture.source.totalReads);
        assertEquals(0, EmptySnapshotObserver.calls);
        assertSame(fixture.observer.snapshots.get(1), fixture.observer.snapshots.get(3));
    }

    @Test
    public void hiddenPanelDoesNotUseSnapshotUntilRestoredWithFreshNativeData() {
        Fixture fixture = new Fixture();
        EmptySnapshotObserver.calls = 0;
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
        assertEquals(0, EmptySnapshotObserver.calls);
        assertEquals(0, fixture.observer.snapshots.size());
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.count = 1;
        fixture.source.totalMs = 3_500;
        fixture.bind(fixture.player);
        fixture.assertRebuffer("1 次 / 3.5 s");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.observer.snapshots.size());
        assertEmptySnapshot(fixture.observer.snapshots.get(0));
        assertEquals(0, EmptySnapshotObserver.calls);
    }

    @Test
    public void fiveErrorFreeRefreshesSkipErrorJoinsForEveryKernel() {
        setSnapshot(0, 0);
        for (int type : new int[]{PlayerSetting.EXO, PlayerSetting.IJK, PlayerSetting.MPV, PlayerSetting.SYSTEM}) {
            Fixture fixture = new Fixture();
            fixture.source.type = type;
            for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
            assertEquals("", fixture.observer.lastErrorText);
            assertFalse(fixture.main.getText().toString().contains("错误  "));
            assertEquals("正常", fixture.row("结论"));
            assertEquals(5, fixture.observer.snapshots.size());
            System.out.println("c63-empty-error type=" + type + " binds=5 joins=" + fixture.observer.errorJoins);
            assertEquals("empty error text does not need either generic join", 0, fixture.observer.errorJoins);
        }
    }

    @Test
    public void nullAndEmptyErrorFieldsBothSkipAssembly() {
        Fixture fixture = new Fixture();
        assertEquals("", fixture.errorText(errorSnapshot(null, null, null, null, false, null)));
        assertEquals("", fixture.errorText(errorSnapshot("", "", "", "", false, "")));
        assertEquals(2, fixture.observer.snapshots.size());
        assertEquals(0, fixture.observer.errorJoins);
    }

    @Test
    public void anySingleErrorFieldOrWhitespaceStillProducesItsOriginalText() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.EXO;
        PlaybackAnalyticsListener.Snapshot[] snapshots = {
                errorSnapshot("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", "", "", "", false, ""),
                errorSnapshot("", "message", "", "", false, ""),
                errorSnapshot("", "", "vendor.decoder", "", false, ""),
                errorSnapshot("", "", "", "diag.123", false, ""),
                errorSnapshot("", "", "", "", true, ""),
                errorSnapshot("", "", "", "", false, "root cause"),
                errorSnapshot("", " ", "", "", false, ""),
                errorSnapshot(" ", "", "", "", false, "")
        };
        String[] expected = {"ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", "message", "decoder vendor.decoder",
                "diagnostic diag.123", "secure required", "cause root cause", " ", " "};
        for (int i = 0; i < snapshots.length; i++) {
            ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", snapshots[i]);
            fixture.bind(fixture.player);
            assertEquals(expected[i], fixture.row("错误"));
            assertEquals(expected[i], fixture.observer.lastErrorText);
            assertEquals("the observer delegates both real error joins", 2 * (i + 1), fixture.observer.errorJoins);
        }
    }

    @Test
    public void decodingErrorsAndMessageTruncationKeepExistingFormatting() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.EXO;
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot",
                errorSnapshot("ERROR_CODE_DECODER_INIT_FAILED", "boom", "vendor.decoder", "diag.123", true, "root cause"));
        String prefix = "ERROR_CODE_DECODER_INIT_FAILED boom / decoder vendor.decoder / diagnostic diag.123 / secure required / cause root cause / ";
        fixture.source.hardDecode = true;
        fixture.bind(fixture.player);
        assertEquals(prefix + "中文说明：硬解失败，设备硬件解码器可能不支持当前视频规格", fixture.row("错误"));
        assertEquals("硬件解码失败：设备可能不支持该视频编码、分辨率、帧率或规格", fixture.row("结论"));
        fixture.source.hardDecode = false;
        fixture.bind(fixture.player);
        assertEquals(prefix + "中文说明：软解/解码流程失败，请尝试切回硬解或更换资源", fixture.row("错误"));
        assertEquals("播放器报错，先看错误行", fixture.row("结论"));
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot",
                errorSnapshot("", "m".repeat(72), "", "", false, "c".repeat(72)));
        fixture.bind(fixture.player);
        assertEquals("m".repeat(72) + " / cause " + "c".repeat(72), fixture.row("错误"));
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot",
                errorSnapshot("", "m".repeat(73), "", "", false, "c".repeat(73)));
        fixture.bind(fixture.player);
        assertEquals("m".repeat(71) + "... / cause " + "c".repeat(71) + "...", fixture.row("错误"));
        assertEquals(8, fixture.observer.errorJoins);
    }

    @Test
    public void clearingErrorAndRestoringHiddenPanelUsesLatestTextWithoutEmptyJoins() {
        Fixture fixture = new Fixture();
        fixture.source.type = PlayerSetting.EXO;
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot",
                errorSnapshot("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", "", "", "", false, ""));
        fixture.bind(fixture.player);
        assertEquals("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", fixture.row("错误"));
        assertEquals(2, fixture.observer.errorJoins);
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", errorSnapshot("", "", "", "", false, ""));
        fixture.bind(fixture.player);
        assertFalse(fixture.main.getText().toString().contains("错误  "));
        assertEquals("正常", fixture.row("结论"));
        int readsBeforeHiding = fixture.observer.snapshots.size();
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
        assertEquals(readsBeforeHiding, fixture.observer.snapshots.size());
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot",
                errorSnapshot("", "new message", "", "", false, ""));
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.bind(fixture.player);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals("new message", fixture.row("错误"));
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", errorSnapshot(null, null, null, null, false, null));
        fixture.bind(fixture.player);
        assertFalse(fixture.main.getText().toString().contains("错误  "));
        assertEquals("", fixture.observer.lastErrorText);
        assertEquals(4, fixture.observer.errorJoins);
    }

    private static PlaybackAnalyticsListener.Snapshot errorSnapshot(String code, String message,
            String decoder, String diagnostic, boolean secure, String cause) {
        return new PlaybackAnalyticsListener.Snapshot("", "", null, "", null,
                0, 0, 0, 0, 0, 0, 0, 0, 0, false, code, message, null, decoder, diagnostic, secure, cause);
    }

    private static void assertEmptySnapshot(PlaybackAnalyticsListener.Snapshot snapshot) {
        assertEquals("", snapshot.state());
        assertEquals("", snapshot.videoDecoderName());
        assertNull(snapshot.videoFormat());
        assertEquals("", snapshot.audioDecoderName());
        assertNull(snapshot.audioFormat());
        assertEquals(0, snapshot.droppedFrames());
        assertEquals(0, snapshot.positionMs());
        assertEquals(0, snapshot.bufferedMs());
        assertEquals(0, snapshot.bandwidthEstimate());
        assertEquals(0, snapshot.lastLoadTimeMs());
        assertEquals(0, snapshot.lastLoadBytes());
        assertEquals(0, snapshot.rebufferCount());
        assertEquals(0, snapshot.rebufferTotalMs());
        assertEquals(0, snapshot.rebufferStartMs());
        assertFalse(snapshot.everReady());
        assertEquals("", snapshot.errorCode());
        assertEquals("", snapshot.errorMessage());
        assertNull(snapshot.errorFormat());
        assertEquals("", snapshot.errorDecoderName());
        assertEquals("", snapshot.errorDiagnosticInfo());
        assertFalse(snapshot.errorSecureDecoderRequired());
        assertEquals("", snapshot.errorCause());
    }

    private static void setSnapshot(int count, long totalMs) {
        var snapshot = new PlaybackAnalyticsListener.Snapshot("", "", null, "", null,
                0, 0, 0, 0, 0, 0, count, totalMs, 0, false, "", "", null, "", "", false, "");
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot", snapshot);
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerShadow source = Shadow.extract(player);
        final PlayerOsdController controller;
        final SnapshotObserver observer;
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

        void bind(PlayerManager player) {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        String errorText(PlaybackAnalyticsListener.Snapshot snapshot) {
            return ReflectionHelpers.callInstanceMethod(controller, "getErrorText",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player),
                    ReflectionHelpers.ClassParameter.from(PlaybackAnalyticsListener.Snapshot.class, snapshot));
        }

        String row(String label) {
            String prefix = label + "  ";
            for (String line : main.getText().toString().split("\n")) {
                if (line.startsWith(prefix)) return line.substring(prefix.length());
            }
            fail("missing diagnostic row: " + label);
            return "";
        }

        void assertRebuffer(String expected) {
            for (String line : main.getText().toString().split("\n")) {
                if (!line.startsWith("播放  ")) continue;
                int start = line.indexOf("重缓冲 ");
                int end = line.indexOf(" / 掉帧 ", start);
                assertEquals("重缓冲 " + expected, line.substring(start, end));
                return;
            }
            fail("missing playback diagnostics row");
        }
    }

    @Implements(value = PlaybackAnalyticsListener.Snapshot.class, isInAndroidSdk = false)
    public static class EmptySnapshotObserver {
        static int calls;

        @Implementation
        protected static PlaybackAnalyticsListener.Snapshot empty() {
            calls++;
            return Shadow.directlyOn(PlaybackAnalyticsListener.Snapshot.class, "empty");
        }
    }

    @Implements(PlayerOsdController.class)
    public static class SnapshotObserver extends PlayerOsdNetworkStrategyTest.ControllerShadow {
        @RealObject PlayerOsdController real;
        final List<PlaybackAnalyticsListener.Snapshot> snapshots = new ArrayList<>();
        boolean insideErrorText;
        int errorJoins;
        String lastErrorText;

        @Implementation
        protected String getErrorText(PlayerManager player, PlaybackAnalyticsListener.Snapshot snapshot) {
            snapshots.add(snapshot);
            boolean previous = insideErrorText;
            insideErrorText = true;
            try {
                lastErrorText = Shadow.directlyOn(real, PlayerOsdController.class, "getErrorText",
                        ReflectionHelpers.ClassParameter.from(PlayerManager.class, player),
                        ReflectionHelpers.ClassParameter.from(PlaybackAnalyticsListener.Snapshot.class, snapshot));
                return lastErrorText;
            } finally {
                insideErrorText = previous;
            }
        }

        @Implementation
        protected String join(String separator, String... values) {
            if (insideErrorText) errorJoins++;
            return Shadow.directlyOn(real, PlayerOsdController.class, "join",
                    ReflectionHelpers.ClassParameter.from(String.class, separator),
                    ReflectionHelpers.ClassParameter.from(String[].class, values));
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int type = PlayerSetting.MPV;
        boolean hardDecode;
        int count;
        long totalMs = 12_000;
        int countReads;
        int totalReads;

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
        protected int getRebufferCount() { countReads++; return count; }

        @Implementation
        protected long getRebufferTotalMs() { totalReads++; return totalMs; }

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
