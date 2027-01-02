package androidx.media3.mpvplayer;

import android.app.Application;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class,
        shadows = {MpvHlsAdRecoveryTest.Native.class, MpvHlsAdRecoveryTest.Options.class,
                MpvHlsAdRecoveryTest.Settings.class})
public class MpvTsProgramsTest {
    private static final String SAMPLE = """
            [{"id":0,"title":"J2 (h264)"},
             {"id":1,"title":"Interactive Information Channel (h264)"},
             {"id":2,"title":"High Definition Jade (h264 [High] 1920x1080 25 fps)"}]
            """;
    private static final String UNKNOWN_VIDEO = "[{\"type\":\"video\",\"id\":3,\"src-id\":821,\"codec\":\"h264\"}]";

    private static MpvPropertySnapshot snapshot() {
        MpvPropertySnapshot state = new MpvPropertySnapshot();
        state.beginFile(12);
        state.update(12, "options/edition", "auto");
        state.update(12, "file-format", "mpegts");
        state.update(12, "seekable", true);
        state.update(12, "current-edition", 0L);
        state.update(12, "edition-list", SAMPLE);
        return state;
    }

    @Test public void waitsForAnUnusableTrackThenSelectsEditionNotPidOnce() {
        var state = snapshot();
        assertEquals(-1, state.autoProgram(12));
        state.update(12, "track-list", MpvPropertySnapshot.TrackList.parse(UNKNOWN_VIDEO));
        assertEquals(-1, state.autoProgram(11));
        assertEquals(2, state.autoProgram(12));
        assertEquals(-1, state.autoProgram(12));
        assertTrue(state.programs(12).get(2).title().contains("Jade"));
    }

    @Test public void ignoresReplacedFilesAndOutOfOrderEvents() {
        var state = snapshot();
        var old = state.programs(12).get(2);
        state.beginFile(13);
        assertTrue(state.programs(13).isEmpty());
        assertNull(state.string("file-format"));
        assertNull(state.integer("current-edition"));
        assertFalse(state.update(12, "edition-list", SAMPLE));
        state.update(13, "track-list", MpvPropertySnapshot.TrackList.parse(UNKNOWN_VIDEO));
        state.update(13, "current-edition", 0L);
        state.update(13, "seekable", true);
        state.update(13, "edition-list", SAMPLE);
        assertEquals(-1, state.autoProgram(13));
        state.update(13, "file-format", "mpegts");
        assertNotSame(old, state.programs(13).get(2));
        assertEquals(2, state.autoProgram(13));
    }

    @Test public void leavesOtherContainersLiveAndSingleProgramsAlone() {
        for (String format : List.of("hls", "dash", "matroska", "mov,mp4", "")) {
            var state = snapshot();
            state.update(12, "file-format", format);
            assertTrue(state.programs(12).isEmpty());
        }
        var state = snapshot();
        state.update(12, "seekable", false);
        assertTrue(state.programs(12).isEmpty());
        state.update(12, "seekable", true);
        state.update(12, "edition-list", "[{\"id\":0}]");
        assertTrue(state.programs(12).isEmpty());
    }

    @Test public void doesNotOverrideExplicitChoicesOrUsableTracks() {
        var state = snapshot();
        state.update(12, "track-list", MpvPropertySnapshot.TrackList.parse(UNKNOWN_VIDEO));
        state.update(12, "options/edition", "0");
        assertEquals(-1, state.autoProgram(12));
        state.update(12, "options/edition", "auto");
        state.noteProgramChoice();
        assertEquals(-1, state.autoProgram(12));
        for (String track : List.of("{\"type\":\"audio\"}", "{\"type\":\"video\",\"demux-w\":720,\"demux-h\":576}")) {
            var tracks = MpvPropertySnapshot.TrackList.parse(UNKNOWN_VIDEO.replace("]", "," + track + "]"));
            assertEquals(-1, MpvTsPrograms.alternative(MpvTsPrograms.parse(SAMPLE), 0, tracks));
        }
    }

    @Test public void rejectsInvalidTablesAndAmbiguousVideoHints() {
        for (String value : List.of("{bad", "[]", "[{},{}]", "[{\"id\":0},{\"id\":0}]", "[{\"id\":0},{\"id\":1.5}]",
                SAMPLE.replace("J2", "x".repeat(513)))) assertTrue(MpvTsPrograms.parse(value).isEmpty());
        var tracks = MpvPropertySnapshot.TrackList.parse(UNKNOWN_VIDEO);
        assertEquals(-1, MpvTsPrograms.alternative(MpvTsPrograms.parse(SAMPLE.replace("1920x1080", "")), 0, tracks));
        assertEquals(-1, MpvTsPrograms.alternative(MpvTsPrograms.parse(SAMPLE.replace("Channel (h264)", "Channel (h264 720x576)")), 0, tracks));
        assertEquals(-1, MpvTsPrograms.alternative(MpvTsPrograms.parse(SAMPLE), 2, tracks));
        assertEquals(1, MpvTsPrograms.alternative(MpvTsPrograms.parse(SAMPLE.replace("Channel (h264)", "Channel (hevc 720x576)").replace("1920x1080", "")), 0, tracks));
    }

    @Test public void onlySustainedUnmatchedMediaCodecBurstsTriggerRecovery() {
        var watch = new MpvTsPrograms.DecoderWatch();
        String warning = "mediacodec decoder: Dropping unmatched MediaCodec packet properties at ts=3706621244";
        for (int i = 0; i < 200; i++) {
            assertFalse(watch.onWarning("ffmpeg", warning, i * 40L));
            assertFalse(watch.onWarning("vd", warning, i * 40L));
            assertFalse(watch.onWarning("ffmpeg", "Packet corrupt", i * 40L));
        }
        for (int i = 0; i < 127; i++) assertFalse(watch.onWarning("ffmpeg", warning, 9_100 + i));
        watch.reset();
        for (int i = 0; i < 127; i++) assertFalse(watch.onWarning("ffmpeg", warning, 9_300 + i));
        assertTrue(watch.onWarning("ffmpeg", warning, 9_900));
        assertFalse(watch.onWarning("ffmpeg", warning, 9_901));
    }

    private static void set(MpvPlayer player, String name, Object value) throws Exception {
        var field = MpvPlayer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private static MpvPlayer loadSample(long positionMs, int result) throws Exception {
        var context = RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(context);
        MpvHlsAdRecoveryTest.Native.commands.clear();
        MpvHlsAdRecoveryTest.Native.loadResult = result;
        var player = new MpvPlayer(context, MpvPlayerConfig.builder(context).build());
        String uri = "http://127.0.0.1:1234/sample.ts";
        player.setMediaItem(MediaItem.fromUri(uri), positionMs);
        set(player, "initialized", true);
        set(player, "currentPlayableUri", uri);
        set(player, "cachedDurationMs", 19_313_000L);
        set(player, "fileLoaded", true);
        set(player, "loadStarted", true);
        set(player, "recoveryVideoTrack", true);
        player.eventProperty("file-format", "mpegts");
        player.eventProperty("seekable", true);
        player.eventProperty("current-edition", 0L);
        player.eventProperty("options/edition", "auto");
        player.eventPropertyNode("edition-list", SAMPLE);
        player.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        return player;
    }

    @Test public void reopensOnceWithResumeAndIgnoresOldDecoderFailure() throws Exception {
        var player = loadSample(63_685, 0);
        var commands = MpvHlsAdRecoveryTest.Native.commands;
        assertEquals(1, commands.size());
        assertEquals("edition=2,start=63.685", commands.get(0).get(4));
        player.logMessage("vd", 10, "Failed to initialize a decoder for codec 'h264'.");
        player.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        assertNull(player.getPlayerError());
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        assertEquals(1, commands.size());
    }

    @Test public void rejectedLoadAtZeroReportsErrorInsteadOfWaitingForStart() throws Exception {
        var player = loadSample(0, -12);
        assertEquals("edition=2", MpvHlsAdRecoveryTest.Native.commands.get(0).get(4));
        assertNotNull(player.getPlayerError());
        assertEquals(Player.STATE_IDLE, player.getPlaybackState());
    }
}
