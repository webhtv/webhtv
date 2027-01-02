package androidx.media3.mpvplayer;

import android.app.Application;
import android.os.SystemClock;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import org.junit.After;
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
    private static final String URI = "http://127.0.0.1:1234/sample.ts";
    private static final String ID = MpvTsRecovery.identity(MpvTsRecovery.source("site", "line", "episode"),
            "history", URI, null, "config");
    private static final String OTHER_ID = MpvTsRecovery.identity(MpvTsRecovery.source("site", "other", "episode"),
            "history", URI, null, "config");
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

    private static MpvPlayerConfig.Builder config() {
        return MpvPlayerConfig.builder(RuntimeEnvironment.getApplication());
    }

    private static MpvPlayer openSample(long positionMs, int result, MpvPlayerConfig config) throws Exception {
        var context = RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(context);
        MpvHlsAdRecoveryTest.Native.commands.clear();
        MpvHlsAdRecoveryTest.Native.writes.clear();
        MpvHlsAdRecoveryTest.Native.loadResult = result;
        var player = new MpvPlayer(context, config);
        player.setMediaItem(MediaItem.fromUri(URI), positionMs);
        set(player, "initialized", true);
        set(player, "currentPlayableUri", URI);
        return player;
    }

    private static void probeSample(MpvPlayer player, String programs) throws Exception {
        set(player, "cachedDurationMs", 19_313_000L);
        set(player, "fileLoaded", true);
        set(player, "loadStarted", true);
        set(player, "recoveryVideoTrack", true);
        player.eventProperty("file-format", "mpegts");
        player.eventProperty("seekable", true);
        player.eventProperty("current-edition", 0L);
        player.eventProperty("options/edition", "auto");
        player.eventPropertyNode("edition-list", programs);
    }

    private static MpvPlayer loadSample(long positionMs, int result) throws Exception {
        var player = openSample(positionMs, result, config().build());
        probeSample(player, SAMPLE);
        player.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        return player;
    }

    // Enter the actual first load after native initialization and surface setup.
    private static void startPrepared(MpvPlayer player) throws Exception {
        var field = MpvPlayer.class.getDeclaredField("mediaReplacementCoordinator");
        field.setAccessible(true);
        var coordinator = (MpvMediaReplacementCoordinator) field.get(player);
        var start = MpvPlayer.class.getDeclaredMethod("startPreparedMedia", long.class);
        start.setAccessible(true);
        start.invoke(player, coordinator.generation());
    }

    private static MpvTsRecovery.Choice choice() {
        return new MpvTsRecovery.Choice(2, MpvTsPrograms.parse(SAMPLE));
    }

    private static void assertOnlyLoad(String options) {
        var commands = MpvHlsAdRecoveryTest.Native.commands;
        assertEquals(1, commands.size());
        assertEquals(List.of("loadfile", URI, "replace", "-1", options), commands.get(0));
    }

    @After public void forgetSample() {
        MpvTsRecovery.forget(ID);
        MpvTsRecovery.forget(OTHER_ID);
    }

    @Test public void softwareRetryStartsAtConfirmedEditionAndPositionWithoutProbingAgain() throws Exception {
        var player = openSample(63_685, 0, config().hwdec("no").build());
        player.bindTsRecovery(ID, new MpvPlayer.TsRetry(ID, choice()));
        startPrepared(player);
        assertOnlyLoad("edition=2,start=63.685");
        assertTrue(player.hasAutomaticallySelectedTsProgram());
        assertFalse(player.isUsingRememberedTsSoftware());
        probeSample(player, SAMPLE);
        player.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        assertOnlyLoad("edition=2,start=63.685");
        assertFalse(MpvTsRecovery.matches(ID, choice(), SystemClock.elapsedRealtime()));
    }

    @Test public void retryRequiresSameIdentityValidChoiceAndRequestedSoftware() throws Exception {
        var retry = new MpvPlayer.TsRetry(ID, choice());
        var hardware = openSample(63_685, 0, config().build());
        hardware.bindTsRecovery(ID, retry);
        startPrepared(hardware);
        assertOnlyLoad("start=63.685");
        assertFalse(hardware.hasAutomaticallySelectedTsProgram());
        for (var invalid : List.of(new MpvPlayer.TsRetry(OTHER_ID, choice()),
                new MpvPlayer.TsRetry(ID, new MpvTsRecovery.Choice(3, choice().programs())))) {
            var player = openSample(63_685, 0, config().hwdec("no").build());
            player.bindTsRecovery(ID, invalid);
            startPrepared(player);
            assertOnlyLoad("start=63.685");
            assertFalse(player.hasAutomaticallySelectedTsProgram());
        }
    }

    @Test public void rejectedDirectRetryReportsErrorWithoutLoadingDefaultEdition() throws Exception {
        var player = openSample(63_685, -12, config().hwdec("no").build());
        player.bindTsRecovery(ID, new MpvPlayer.TsRetry(ID, choice()));
        startPrepared(player);
        assertOnlyLoad("edition=2,start=63.685");
        assertNotNull(player.getPlayerError());
        assertEquals(Player.STATE_IDLE, player.getPlaybackState());
    }

    @Test public void rememberedSoftwareIsFileLocalAndReplacementStartsClean() throws Exception {
        MpvTsRecovery.remember(ID, choice(), SystemClock.elapsedRealtime());
        var player = openSample(63_685, 0, config().build());
        player.bindTsRecovery(ID, null);
        probeSample(player, SAMPLE);
        assertTrue(MpvHlsAdRecoveryTest.Native.commands.isEmpty());
        player.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        assertOnlyLoad("edition=2,start=63.685,hwdec=no");
        assertTrue(player.isUsingRememberedTsSoftware());
        assertTrue(player.hasAutomaticallySelectedTsProgram());
        assertTrue(player.decoderOptionsForNextItem().isEmpty());
        assertFalse(MpvHlsAdRecoveryTest.Native.writes.stream().anyMatch(s -> s.startsWith("hwdec=")));

        player.setMediaItem(MediaItem.fromUri(URI + "?next"), 4_000);
        assertFalse(player.isUsingRememberedTsSoftware());
        assertFalse(player.hasAutomaticallySelectedTsProgram());
        set(player, "initialized", true);
        set(player, "currentPlayableUri", URI + "?next");
        startPrepared(player);
        var commands = MpvHlsAdRecoveryTest.Native.commands;
        assertEquals(2, commands.size());
        assertEquals("start=4.000", commands.get(1).get(4));
    }

    @Test public void manualDecodeForgetKeepsCurrentFileOverrideUntilReplacement() throws Exception {
        MpvTsRecovery.remember(ID, choice(), SystemClock.elapsedRealtime());
        var player = openSample(63_685, 0, config().build());
        player.bindTsRecovery(ID, null);
        probeSample(player, SAMPLE);
        player.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        assertOnlyLoad("edition=2,start=63.685,hwdec=no");
        player.forgetTsRecovery();
        assertFalse(MpvTsRecovery.matches(ID, choice(), SystemClock.elapsedRealtime()));
        assertTrue(player.isUsingRememberedTsSoftware());
        assertTrue(player.hasAutomaticallySelectedTsProgram());
        var next = openSample(63_685, 0, config().build());
        next.bindTsRecovery(ID, null);
        probeSample(next, SAMPLE);
        next.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        assertOnlyLoad("edition=2,start=63.685");
        assertFalse(next.isUsingRememberedTsSoftware());
    }

    @Test public void manualProgramChoiceForgetsRememberedSoftware() throws Exception {
        MpvTsRecovery.remember(ID, choice(), SystemClock.elapsedRealtime());
        var player = openSample(63_685, 0, config().build());
        player.bindTsRecovery(ID, null);
        probeSample(player, SAMPLE);
        assertTrue(player.selectTsProgram(player.getTsPrograms().get(1)));
        assertOnlyLoad("edition=1,start=63.685");
        assertFalse(player.hasAutomaticallySelectedTsProgram());
        assertFalse(MpvTsRecovery.matches(ID, choice(), SystemClock.elapsedRealtime()));
    }

    @Test public void changedIdentityOrProgramTableDoesNotReuseRememberedSoftware() throws Exception {
        MpvTsRecovery.remember(ID, choice(), SystemClock.elapsedRealtime());
        var other = openSample(63_685, 0, config().build());
        other.bindTsRecovery(OTHER_ID, null);
        probeSample(other, SAMPLE);
        other.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        assertOnlyLoad("edition=2,start=63.685");
        assertFalse(other.isUsingRememberedTsSoftware());
        assertTrue(MpvTsRecovery.matches(ID, choice(), SystemClock.elapsedRealtime()));

        var changed = openSample(63_685, 0, config().build());
        changed.bindTsRecovery(ID, null);
        probeSample(changed, SAMPLE.replace("J2", "Different service"));
        changed.eventPropertyNode("track-list", UNKNOWN_VIDEO);
        assertOnlyLoad("edition=2,start=63.685");
        assertFalse(changed.isUsingRememberedTsSoftware());
        assertFalse(MpvTsRecovery.matches(ID, choice(), SystemClock.elapsedRealtime()));
    }

    @Test public void rememberedSoftwareRespectsDecoderOutputAndFallbackSettings() throws Exception {
        MpvTsRecovery.remember(ID, choice(), SystemClock.elapsedRealtime());
        for (var settings : List.of(config().hwdec("no"), config().vo("mediacodec_embed"),
                config().option("hwdec-software-fallback", "no"))) {
            var player = openSample(63_685, 0, settings.build());
            player.bindTsRecovery(ID, null);
            probeSample(player, SAMPLE);
            player.eventPropertyNode("track-list", UNKNOWN_VIDEO);
            assertOnlyLoad("edition=2,start=63.685");
            assertFalse(player.isUsingRememberedTsSoftware());
        }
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
