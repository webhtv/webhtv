package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;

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
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdMediaBitrateReuseTest.PlayerShadow.class,
        PlayerOsdMediaBitrateReuseTest.BitrateObserver.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdMediaBitrateReuseTest {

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
    public void observerDelegatesToRealBitrateSelectionAndSum() {
        Fixture fixture = new Fixture();
        Format video = format(2_000_000, 3_000_000);
        Format audio = format(Format.NO_VALUE, 200_000);
        int selected = ReflectionHelpers.callInstanceMethod(fixture.controller, "formatBitrateValue",
                ReflectionHelpers.ClassParameter.from(Format.class, video));
        assertEquals(3_000_000, selected);
        assertEquals(0, fixture.observer.parses);
        assertEquals(3_200_000L, fixture.sum(video, audio));
        assertTrue(fixture.observer.parses >= 2);
        assertEquals(1, fixture.observer.sums);
    }

    @Test
    public void fiveSumsOfPositiveVideoAndAudioParseEachFormatOnce() {
        Fixture fixture = new Fixture();
        Format video = format(1_000_000, Format.NO_VALUE);
        Format audio = format(200_000, Format.NO_VALUE);
        for (int i = 0; i < 5; i++) assertEquals(1_200_000L, fixture.sum(video, audio));
        System.out.println("c59-media-bitrate sums=5 parses=" + fixture.observer.parses);
        assertEquals(10, fixture.observer.parses);
        assertEquals(List.of(video, audio, video, audio, video, audio, video, audio, video, audio),
                fixture.observer.formats);
    }

    @Test
    public void nullUnknownAndZeroFormatsRetainTotalsAndSkipNullParsing() {
        Fixture fixture = new Fixture();
        Format unknown = format(Format.NO_VALUE, Format.NO_VALUE);
        Format zero = format(0, 0);
        Format positive = format(0, 300_000);
        Format[][] pairs = {{null, null}, {unknown, zero}, {null, unknown}, {zero, null}, {positive, null}, {null, positive}};
        long[] totals = {0, 0, 0, 0, 300_000, 300_000};
        for (int i = 0; i < pairs.length; i++) assertEquals(totals[i], fixture.sum(pairs[i][0], pairs[i][1]));
        assertEquals(6, fixture.observer.parses);
        assertEquals(List.of(unknown, zero, unknown, zero, positive, positive), fixture.observer.formats);
    }

    @Test
    public void averagePeakAndCombinedBitrateSelectionStillFeedsALongSum() {
        Fixture fixture = new Fixture();
        Format average = format(2_000_000, Format.NO_VALUE);
        Format peak = format(Format.NO_VALUE, 3_000_000);
        Format both = format(1_000_000, 4_000_000);
        assertEquals(5_000_000L, fixture.sum(average, peak));
        assertEquals(6_000_000L, fixture.sum(both, average));
        Format maximum = format(Integer.MAX_VALUE, Format.NO_VALUE);
        assertEquals(4_294_967_294L, fixture.sum(maximum, maximum));
        assertEquals(6, fixture.observer.parses);
    }

    @Test
    public void nextCallUsesNewFormatsWithoutReusingAnEarlierTotal() {
        Fixture fixture = new Fixture();
        Format first = format(1_000_000, Format.NO_VALUE);
        Format changed = format(3_000_000, Format.NO_VALUE);
        assertEquals(1_000_000L, fixture.sum(first, null));
        assertEquals(3_000_000L, fixture.sum(changed, null));
        assertEquals(0L, fixture.sum(null, null));
        assertEquals(4_000_000L, fixture.sum(first, changed));
        assertEquals(4, fixture.observer.parses);
    }

    @Test
    public void realNetworkVerdictKeepsStrictThirtyPercentMarginAndFreshAudio() {
        Fixture fixture = new Fixture();
        Format video = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
                .setWidth(1920).setHeight(1080).setFrameRate(24f).setAverageBitrate(1_000_000).build();
        Format audio = new Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setChannelCount(2).setSampleRate(48_000).setAverageBitrate(200_000).build();
        long[] bandwidths = {1_559_999, 1_560_000, 1_560_001};
        String[] expected = {"网速可能低于资源码率", "正常", "正常"};
        for (int i = 0; i < bandwidths.length; i++) {
            snapshot(video, audio, bandwidths[i]);
            fixture.bind(fixture.player);
            assertEquals(expected[i], fixture.row("结论"));
        }
        audio = audio.buildUpon().setAverageBitrate(400_000).build();
        snapshot(video, audio, 1_560_000);
        fixture.bind(fixture.player);
        assertEquals("网速可能低于资源码率", fixture.row("结论"));
        assertEquals(4, fixture.observer.sums);
        assertEquals(8, fixture.observer.parses);
    }

    @Test
    public void hiddenAndLocalPanelsDoNotComputeNetworkMediaTotals() {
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
        assertEquals(0, fixture.observer.sums);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.source.url = "file:///storage/movie.mkv";
        fixture.bind(fixture.player);
        assertEquals("正常", fixture.row("结论"));
        assertEquals(0, fixture.observer.sums);
        fixture.source.url = "https://example.invalid/movie.mkv";
        fixture.bind(fixture.player);
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals("正常", fixture.row("结论"));
        assertEquals(1, fixture.observer.sums);
        assertEquals(0, fixture.observer.parses);
    }

    private static Format format(int average, int peak) {
        return new Format.Builder().setAverageBitrate(average).setPeakBitrate(peak).build();
    }

    private static void snapshot(Format video, Format audio, long bandwidth) {
        ReflectionHelpers.setStaticField(PlaybackAnalyticsListener.class, "snapshot",
                new PlaybackAnalyticsListener.Snapshot("", "", video, "", audio,
                        0, 0, 0, bandwidth, 0, 0, 0, 0, 0, false, "", "", null, "", "", false, ""));
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerShadow source = Shadow.extract(player);
        final PlayerOsdController controller;
        final BitrateObserver observer;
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

        String row(String label) {
            String prefix = label + "  ";
            for (String line : main.getText().toString().split("\n")) {
                if (line.startsWith(prefix)) return line.substring(prefix.length());
            }
            fail("missing diagnostic row: " + label);
            return "";
        }

        long sum(Format video, Format audio) {
            return ReflectionHelpers.callInstanceMethod(controller, "getMediaBitrate",
                    ReflectionHelpers.ClassParameter.from(Format.class, video),
                    ReflectionHelpers.ClassParameter.from(Format.class, audio));
        }
    }

    @Implements(PlayerOsdController.class)
    public static class BitrateObserver extends PlayerOsdNetworkStrategyTest.ControllerShadow {
        @RealObject PlayerOsdController real;
        boolean insideSum;
        int sums;
        int parses;
        final List<Format> formats = new ArrayList<>();

        @Implementation
        protected long getMediaBitrate(Format video, Format audio) {
            sums++;
            boolean previous = insideSum;
            insideSum = true;
            try {
                return Shadow.directlyOn(real, PlayerOsdController.class, "getMediaBitrate",
                        ReflectionHelpers.ClassParameter.from(Format.class, video),
                        ReflectionHelpers.ClassParameter.from(Format.class, audio));
            } finally {
                insideSum = previous;
            }
        }

        @Implementation
        protected int formatBitrateValue(Format format) {
            if (insideSum) {
                parses++;
                formats.add(format);
            }
            return Shadow.directlyOn(real, PlayerOsdController.class, "formatBitrateValue",
                    ReflectionHelpers.ClassParameter.from(Format.class, format));
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        String url = "https://example.invalid/movie.mkv";

        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) { }

        @Implementation
        protected boolean isExo() { return true; }

        @Implementation
        protected int getPlayerType() { return PlayerSetting.EXO; }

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
    }
}
