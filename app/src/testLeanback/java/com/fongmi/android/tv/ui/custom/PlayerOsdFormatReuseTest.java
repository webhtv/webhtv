package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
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
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, instrumentedPackages = "androidx.media3.common.Format",
        shadows = {PlayerOsdFormatReuseTest.BuildObserver.class,
                PlayerOsdFormatReuseTest.PlayerShadow.class,
                PlayerOsdNetworkStrategyTest.ControllerShadow.class,
                PlayerOsdNetworkStrategyTest.GpuShadow.class,
                PlayerOsdNetworkStrategyTest.ResourceShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdFormatReuseTest {

    private boolean originalDiagnostics;
    private Locale originalLocale;

    @Before
    public void enableDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        originalLocale = Locale.getDefault();
        PlayerSetting.putOsdDiagnostics(true);
        Locale.setDefault(Locale.US);
        BuildObserver.calls = 0;
    }

    @After
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        BuildObserver.calls = 0;
    }

    @Test
    public void builderObserverStillCreatesTheRealFormat() {
        var builder = new Format.Builder().setId("observed").setWidth(1234).setHeight(567);
        BuildObserver.calls = 0;
        Format result = builder.build();
        assertEquals("observed", result.id);
        assertEquals(1234, result.width);
        assertEquals(567, result.height);
        assertEquals(1, BuildObserver.calls);
    }

    @Test
    public void sameCompleteFormatSkipsFiveCopies() {
        Fixture fixture = new Fixture();
        Format same = completeVideo(1920, 1080);
        BuildObserver.calls = 0;
        Format result = null;
        for (int i = 0; i < 5; i++) result = fixture.merge(same, same);
        System.out.println("c49-format-self merges=5 builds=" + BuildObserver.calls);
        assertEquals("merging a Format with itself must not build a copy", 0, BuildObserver.calls);
        assertSame(same, result);
    }

    @Test
    public void sameIncompleteFormatKeepsMissingAndEmptyValuesWithoutCopying() {
        Fixture fixture = new Fixture();
        Format same = new Format.Builder().setSampleMimeType("").setCodecs("")
                .setWidth(0).setHeight(-1).setFrameRate(Format.NO_VALUE).build();
        BuildObserver.calls = 0;
        Format result = fixture.merge(same, same);
        assertEquals("", result.sampleMimeType);
        assertEquals("", result.codecs);
        assertEquals(0, result.width);
        assertEquals(-1, result.height);
        assertEquals(-1f, result.frameRate, 0f);
        assertEquals(0, BuildObserver.calls);
        assertSame(same, result);
    }

    @Test
    public void distinctFallbackStillFillsEveryOriginalFieldWithoutMutatingInputs() {
        Fixture fixture = new Fixture();
        Format primary = new Format.Builder().setId("primary").setSampleMimeType("").setCodecs("").build();
        Format fallback = completeVideo(1280, 720);
        BuildObserver.calls = 0;
        Format merged = fixture.merge(primary, fallback);
        assertEquals(1, BuildObserver.calls);
        assertNotSame(primary, merged);
        assertEquals("primary", merged.id);
        assertEquals(MimeTypes.VIDEO_H264, merged.sampleMimeType);
        assertEquals("avc1.640028", merged.codecs);
        assertEquals(1280, merged.width);
        assertEquals(720, merged.height);
        assertEquals(24f, merged.frameRate, 0f);
        assertEquals(2_000_000, merged.averageBitrate);
        assertEquals(ColorInfo.SDR_BT709_LIMITED, merged.colorInfo);
        assertEquals("", primary.sampleMimeType);
        assertEquals("", primary.codecs);
        assertEquals(-1, primary.width);
        assertEquals(-1, primary.averageBitrate);
        assertEquals(1280, fallback.width);
    }

    @Test
    public void equalButDistinctFormatsRemainOnTheOriginalCopyPath() {
        Fixture fixture = new Fixture();
        Format primary = completeVideo(1920, 1080);
        Format fallback = completeVideo(1920, 1080);
        assertNotSame(primary, fallback);
        assertEquals(primary, fallback);
        BuildObserver.calls = 0;
        Format merged = fixture.merge(primary, fallback);
        assertEquals(primary, merged);
        assertNotSame(primary, merged);
        assertEquals(1, BuildObserver.calls);
    }

    @Test
    public void nullInputsKeepTheirExistingReturnValuesWithoutBuilding() {
        Fixture fixture = new Fixture();
        Format format = completeVideo(1920, 1080);
        BuildObserver.calls = 0;
        assertNull(fixture.merge(null, null));
        assertSame(format, fixture.merge(null, format));
        assertSame(format, fixture.merge(format, null));
        assertEquals(0, BuildObserver.calls);
    }

    @Test
    public void actualDiagnosticsWithTheSameTrackFormatKeepVideoTextAndFreshChanges() {
        Fixture fixture = new Fixture();
        fixture.source.setVideo(completeVideo(1920, 1080));
        BuildObserver.calls = 0;
        for (int i = 0; i < 5; i++) fixture.bind();
        fixture.assertVideoContains("分辨率 1920x1080");
        fixture.assertVideoContains("帧率 24fps");
        fixture.assertVideoContains("码率 2.0Mbps");
        System.out.println("c49-format-diagnostics binds=5 builds=" + BuildObserver.calls);
        assertEquals(5, fixture.source.formatReads);
        assertEquals(0, BuildObserver.calls);
        fixture.source.setVideo(completeVideo(1280, 720));
        BuildObserver.calls = 0;
        fixture.bind();
        fixture.assertVideoContains("分辨率 1280x720");
        assertEquals(6, fixture.source.formatReads);
        assertEquals(0, BuildObserver.calls);
    }

    private static Format completeVideo(int width, int height) {
        return new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setCodecs("avc1.640028")
                .setWidth(width).setHeight(height).setFrameRate(24f).setAverageBitrate(2_000_000)
                .setColorInfo(ColorInfo.SDR_BT709_LIMITED).build();
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final PlayerShadow source = Shadow.extract(player);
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
            ReflectionHelpers.setField(controller, "diagnosticsVisible", true);
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1280, 720);
        }

        Format merge(Format primary, Format fallback) {
            return ReflectionHelpers.callInstanceMethod(controller, "mergeFormat",
                    ReflectionHelpers.ClassParameter.from(Format.class, primary),
                    ReflectionHelpers.ClassParameter.from(Format.class, fallback));
        }

        void bind() {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void assertVideoContains(String expected) {
            for (String line : main.getText().toString().split("\n")) {
                if (!line.startsWith("视频  ")) continue;
                assertTrue(line, line.contains(expected));
                return;
            }
            fail("missing video diagnostics row");
        }
    }

    @Implements(value = Format.Builder.class, isInAndroidSdk = false)
    public static class BuildObserver {
        static int calls;
        @RealObject Format.Builder real;

        @Implementation
        protected Format build() {
            calls++;
            return Shadow.directlyOn(real, Format.Builder.class, "build");
        }
    }

    @Implements(value = PlayerManager.class, callThroughByDefault = false)
    public static class PlayerShadow {
        int formatReads;
        Format video;
        Tracks tracks = Tracks.EMPTY;

        void setVideo(Format value) {
            video = value;
            tracks = new Tracks(List.of(new Tracks.Group(new TrackGroup(value), false,
                    new int[]{C.FORMAT_HANDLED}, new boolean[]{true})));
        }

        @Implementation
        protected void __constructor__(PlayerManager.Callback callback) { }

        @Implementation
        protected boolean isExo() { return false; }

        @Implementation
        protected boolean isMpv() { return true; }

        @Implementation
        protected int getPlayerType() { return PlayerSetting.MPV; }

        @Implementation
        protected String getUrl() { return "file:///storage/movie.mkv"; }

        @Implementation
        protected int getPlaybackState() { return androidx.media3.common.Player.STATE_READY; }

        @Implementation
        protected Format getVideoFormat() { formatReads++; return video; }

        @Implementation
        protected Tracks getCurrentTracks() { return tracks; }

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
