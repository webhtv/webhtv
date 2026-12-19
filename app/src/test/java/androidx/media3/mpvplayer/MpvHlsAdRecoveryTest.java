package androidx.media3.mpvplayer;

import static is.xyz.mpv.MPVLib.MpvEvent.*;
import static org.junit.Assert.*;

import android.app.Application;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import is.xyz.mpv.MPVLib;

/** Replay the device callbacks through the adapter. Only the JNI and setting edges are fake. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class,
        shadows = {MpvHlsAdRecoveryTest.Native.class, MpvHlsAdRecoveryTest.Settings.class,
                MpvHlsAdRecoveryTest.Options.class})
public class MpvHlsAdRecoveryTest {
    private static final String URI = "http://127.0.0.1:1234/current.m3u8";
    private MpvPlayer player;

    @Implements(com.fongmi.android.tv.setting.Setting.class)
    public static class Settings {
        @Implementation protected static boolean isAdblock() { return true; }
    }

    @Implements(com.fongmi.android.tv.player.mpv.MpvConfigStore.class)
    public static class Options {
        @Implementation protected static String getOptionValue(String key) { return null; }
    }

    @Implements(MPVLib.class)
    public static class Native {
        static final List<List<String>> commands = new ArrayList<>();
        static int seekResult, loadResult;
        static boolean buffering;

        @Implementation protected static int command(String[] args) {
            commands.add(List.of(args));
            if ("seek".equals(args[0])) endAtSeek = options.get("end");
            return "seek".equals(args[0]) ? seekResult : loadResult;
        }
        @Implementation protected static Boolean getPropertyBoolean(String name) {
            return "paused-for-cache".equals(name) && buffering;
        }
        static final List<String> writes = new ArrayList<>();
        static final java.util.Map<String, String> options = new java.util.HashMap<>();
        static boolean rejectRestore;
        static String endAtSeek;
        static Double durationSeconds;
        static Double playbackTimeSeconds;

        @Implementation protected static String getPropertyString(String name) {
            return name.startsWith("options/") ? options.get(name.substring(8)) : null;
        }
        @Implementation protected static Double getPropertyDouble(String name) {
            if ("duration".equals(name)) return durationSeconds;
            if ("playback-time".equals(name)) return playbackTimeSeconds;
            return null;
        }
        @Implementation protected static int setPropertyDouble(String name, double value) {
            writes.add(name + "=" + value);
            return 0;
        }
        @Implementation protected static int setPropertyString(String name, String value) {
            writes.add(name + "=" + value);
            if (name.startsWith("file-local-options/")) {
                String option = name.substring("file-local-options/".length());
                if (rejectRestore && option.equals("end") && value.equals("none")) return -12;
                options.put(option, "1696.994".equals(value) ? "1696.99" : value);
            }
            return 0;
        }
        @Implementation protected static int setPropertyBoolean(String name, boolean value) { return 0; }
    }

    @Before public void open() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(context);
        Native.commands.clear();
        Native.writes.clear();
        Native.options.clear();
        Native.options.putAll(java.util.Map.of("end", "none", "length", "none", "ab-loop-a", "no",
                "ab-loop-b", "no", "keep-open", "no", "keep-open-pause", "yes", "loop-file", "no"));
        Native.rejectRestore = false;
        Native.endAtSeek = null;
        Native.durationSeconds = null;
        Native.playbackTimeSeconds = null;
        Native.seekResult = Native.loadResult = 0;
        Native.buffering = false;
        player = new MpvPlayer(context, MpvPlayerConfig.builder(context).build());
        player.setMediaItem(MediaItem.fromUri(URI));
        set("initialized", true);
        set("fileLoaded", true);
        set("loadStarted", true);
        set("currentLikelyHls", true);
        set("currentPlayableUri", URI);
        set("playbackRestarted", true);
        set("playbackState", Player.STATE_READY);
        set("playWhenReady", true);
        clip(298560, 317626, 825507);
    }

    private void set(String name, Object value) throws Exception {
        var field = MpvPlayer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private void clip(long start, long end, long duration) throws Exception {
        set("cachedDurationMs", duration);
        set("cachedPositionMs", start - 17);
        var field = MpvPlayer.class.getDeclaredField("hlsAdBoundary");
        field.setAccessible(true);
        ((MpvHlsAdBoundaryState) field.get(player)).arm(new HlsAdTimeline.Range(start, end));
    }

    private void eof() {
        player.endFile(MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF, 0, null);
    }

    private void assertReload(String target) {
        var cmd = Native.commands.get(Native.commands.size() - 1);
        assertEquals("loadfile", cmd.get(0));
        assertEquals(URI, cmd.get(1));
        assertTrue(cmd.get(4).contains("start=" + target));
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
    }

    @Test public void unloadedMidrollReopensWithoutSeekingDeadFileOrPublishingReady() {
        eof();
        player.eventProperty("paused-for-cache", false);
        assertEquals(1, Native.commands.size());
        assertReload("317.626");
    }

    @Test public void acceptedSeekThatThenUnloadsUsesOneReloadAndIgnoresOldIdle() {
        player.eventProperty("eof-reached", true);
        assertEquals(List.of("seek", "317.626", "absolute+exact"), Native.commands.get(0));
        player.eventProperty("paused-for-cache", false);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        eof();
        eof();
        player.event(MPV_EVENT_IDLE);
        player.eventProperty("idle-active", true);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        assertEquals(2, Native.commands.size());
        assertReload("317.626");
    }

    @Test public void seekRejectedReloadsOnceAndLoadFailureIsVisible() {
        Native.seekResult = -12;
        Native.loadResult = -12;
        player.eventProperty("eof-reached", true);
        player.eventProperty("paused-for-cache", false);
        assertEquals(2, Native.commands.size());
        assertEquals("loadfile", Native.commands.get(1).get(0));
        assertNotNull(player.getPlayerError());
        assertEquals(Player.STATE_IDLE, player.getPlaybackState());
    }

    @Test public void reloadRequiresNewFileRestartAndRealProgress() {
        eof();
        player.event(MPV_EVENT_START_FILE);
        player.event(MPV_EVENT_FILE_LOADED);
        player.eventProperty("paused-for-cache", false);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        position(298.543);
        position(317.626);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        position(318.020);
        assertEquals(Player.STATE_READY, player.getPlaybackState());
        assertEquals(1, Native.commands.size());
    }

    private void position(double seconds) {
        player.eventProperty("time-pos", seconds);
        ShadowLooper.getShadowMainLooper().idleFor(Duration.ofMillis(60));
    }

    @Test public void propertyEofOnLiveFileSeeksOnlyAndWaitsForProgress() {
        player.eventProperty("eof-reached", true);
        player.eventProperty("paused-for-cache", false);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(317.650);
        position(317.980);
        assertEquals(Player.STATE_READY, player.getPlaybackState());
        assertEquals(List.of(List.of("seek", "317.626", "absolute+exact")), Native.commands);
    }

    @Test public void crossingMidrollThenImmediateEofKeepsRequestedEpisode() throws Exception {
        clip(1696994, 1714360, 2859120);
        set("cachedPositionMs", 985715L);
        player.handleSeek(0, 2547032, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(2547.032);
        eof();
        assertEquals(2, Native.commands.size());
        assertReload("2547.032");
    }

    @Test public void silentSeekTimesOutOnceThenReportsFailure() {
        player.eventProperty("eof-reached", true);
        advanceWindow();
        assertReload("317.626");
        advanceWindow();
        assertNotNull(player.getPlayerError());
        assertEquals(2, Native.commands.size());
    }

    @Test public void pausedOrCacheBlockedRecoveryNeverForcesPlayback() {
        player.eventProperty("eof-reached", true);
        player.pause();
        advanceWindow();
        assertFalse(player.getPlayWhenReady());
        assertEquals(1, Native.commands.size());
        Native.buffering = true;
        player.eventProperty("paused-for-cache", true);
        player.play();
        advanceWindow();
        assertEquals(1, Native.commands.size());
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        player.eventProperty("paused-for-cache", false);
        Native.buffering = false;
        advanceWindow();
        assertReload("317.626");
    }

    @Test public void cachePausedWithoutTrueTransitionRearmsDeadlineWhenCacheClears() {
        eof();
        assertReload("317.626");
        player.event(MPV_EVENT_START_FILE);
        player.event(MPV_EVENT_FILE_LOADED);
        // Native is already paused-for-cache without emitting a fresh true callback after reload.
        Native.buffering = true;
        advanceWindow();
        assertNull(player.getPlayerError());
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        // When cache later clears, the deadline must re-arm so a silent stall does not hang forever.
        Native.buffering = false;
        player.eventProperty("paused-for-cache", false);
        advanceWindow();
        assertNotNull(player.getPlayerError());
        assertEquals(1, Native.commands.size());
    }

    private void advanceWindow() {
        ShadowLooper.getShadowMainLooper().idleFor(Duration.ofSeconds(16));
    }

    @Test public void manualSeekCancelsPendingRecoveryAndTimer() {
        player.eventProperty("eof-reached", true);
        player.handleSeek(0, 510000, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(510.04);
        advanceWindow();
        assertEquals(Player.STATE_READY, player.getPlaybackState());
        assertEquals(2, Native.commands.size());
    }

    @Test public void terminalAdAndRealEndNeverReloadPastTheTail() throws Exception {
        clip(298560, 317626, 317626);
        eof();
        assertTrue(Native.commands.isEmpty());
        assertEquals(Player.STATE_ENDED, player.getPlaybackState());
    }

    @Test public void unrelatedEofAndDecodeFailureAreNotAds() throws Exception {
        set("cachedPositionMs", 825500L);
        eof();
        assertTrue(Native.commands.isEmpty());
        assertEquals(Player.STATE_ENDED, player.getPlaybackState());
    }

    @Test public void explicitNativeErrorDoesNotReopenAtAnAd() {
        player.endFile(MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR, -12, "failed");
        assertTrue(Native.commands.isEmpty());
        assertNotNull(player.getPlayerError());
    }

    @Test public void fourTvFilesEachReloadOnlyTheirOwnAdEnd() throws Exception {
        long[][] samples = {{296560, 315626, 901347}, {299640, 318706, 853707},
                {298040, 317106, 833067}, {298560, 317626, 825507}};
        String[] starts = {"315.626", "318.706", "317.106", "317.626"};
        for (int i = 0; i < samples.length; i++) {
            long[] sample = samples[i];
            clip(sample[0], sample[1], sample[2]);
            eof();
            assertReload(starts[i]);
            player.event(MPV_EVENT_START_FILE);
            player.event(MPV_EVENT_FILE_LOADED);
            player.event(MPV_EVENT_PLAYBACK_RESTART);
            position(sample[1] / 1000.0);
            position(sample[1] / 1000.0 + 0.55);
            assertEquals(Player.STATE_READY, player.getPlaybackState());
        }
        assertEquals(4, Native.commands.size());
    }

    @Test public void idleFileAndDuplicateIdleCannotSeekOrStartAnExtraLoad() {
        player.eventProperty("idle-active", true);
        player.event(MPV_EVENT_IDLE);
        player.eventProperty("eof-reached", true);
        assertEquals(1, Native.commands.size());
        assertReload("317.626");
    }

    @Test public void clipRequiresKnownBaselineAndHonorsUserEnd() throws Exception {
        Native.options.remove("length");
        armPlan();
        assertTrue(Native.writes.isEmpty());
    }

    @Test public void explicitClipIsNotOverwritten() throws Exception {
        Native.options.put("end", "780");
        armPlan();
        assertTrue(Native.writes.isEmpty());
    }

    @Test public void armedClipIsRestoredBeforeSeekingAndNotWrittenEveryTick() throws Exception {
        armPlan();
        assertEquals("1696.99", Native.options.get("end"));
        player.handleSeek(0, 2547032, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        assertEquals("none", Native.endAtSeek);
        assertEquals("no", Native.options.get("keep-open"));
        int count = Native.writes.size();
        position(2547.100);
        position(2547.620);
        assertEquals(count, Native.writes.size());
    }

    @Test public void failureToRestoreDoesNotRetryOnEveryPositionTick() throws Exception {
        armPlan();
        Native.rejectRestore = true;
        player.handleSeek(0, 2547032, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        int count = Native.writes.size();
        position(2547.100);
        position(2547.620);
        assertEquals(count, Native.writes.size());
    }

    private void armPlan() throws Exception {
        var field = MpvPlayer.class.getDeclaredField("hlsAdBoundary");
        field.setAccessible(true);
        var boundary = (MpvHlsAdBoundaryState) field.get(player);
        boundary.clear();
        String lead = HlsAdTimelineTest.segment("main/0.ts", "1696.994");
        String tail = HlsAdTimelineTest.segment("main/1.ts", "1144.76");
        boundary.bindCommittedTimeline(URI, HlsAdTimeline.from(
                HlsAdTimelineTest.playlist(lead, HlsAdTimelineTest.segment("ad/0.ts", "17.366"), tail),
                HlsAdTimelineTest.playlist(lead, tail)));
        set("cachedDurationMs", 2859120L);
        position(985.715);
    }

    @Test public void unloadedFileRetainsSelectedTracksAndSpeed() {
        player.eventProperty("aid", "2");
        player.eventProperty("sid", "no");
        player.setPlaybackSpeed(1.5f);
        Native.writes.clear();
        eof();
        player.event(MPV_EVENT_START_FILE);
        player.event(MPV_EVENT_FILE_LOADED);
        assertTrue(Native.writes.contains("aid=2"));
        assertTrue(Native.writes.contains("sid=no"));
        assertTrue(Native.writes.contains("speed=1.5"));
    }

    @Test public void duplicateEofAfterReplacementStartBeforeFileLoadedKeepsRecoveryAlive() {
        player.eventProperty("aid", "2");
        player.setPlaybackSpeed(1.5f);
        Native.writes.clear();
        eof();
        assertReload("317.626");
        player.event(MPV_EVENT_START_FILE);
        player.eventProperty("eof-reached", true);
        eof();
        player.event(MPV_EVENT_IDLE);
        player.eventProperty("idle-active", true);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        assertNull(player.getPlayerError());
        assertEquals(1, Native.commands.size());
        player.event(MPV_EVENT_FILE_LOADED);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        position(317.626);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        position(318.020);
        assertEquals(Player.STATE_READY, player.getPlaybackState());
        assertTrue(Native.writes.contains("aid=2"));
        assertTrue(Native.writes.contains("speed=1.5"));
    }

    @Test public void reopenEofBeforeFileLoadedWithoutLoadFailsOnceWithoutEndingEpisode() {
        eof();
        assertReload("317.626");
        player.event(MPV_EVENT_START_FILE);
        eof();
        player.event(MPV_EVENT_IDLE);
        player.eventProperty("idle-active", true);
        advanceWindow();
        assertNotNull(player.getPlayerError());
        assertEquals(Player.STATE_IDLE, player.getPlaybackState());
        assertEquals(1, Native.commands.size());
    }

    @Test public void manualWatchSeekSurvivesEarlyProgressBefore159msEof() throws Exception {
        clip(1696994, 1714360, 2859120);
        set("cachedPositionMs", 985715L);
        player.handleSeek(0, 2547032, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        // Keyframe lands slightly ahead of target, then advances 60ms before the 159ms EOF.
        position(2547.300);
        position(2547.360);
        eof();
        assertEquals(2, Native.commands.size());
        assertReload("2547.032");
    }

    @Test public void pausedManualWatchSeekSurvivesImmediateEofWithoutForcingPlayback() throws Exception {
        clip(1696994, 1714360, 2859120);
        set("cachedPositionMs", 985715L);
        set("playWhenReady", false);
        player.handleSeek(0, 2547032, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(2547.032);
        eof();
        assertEquals(2, Native.commands.size());
        assertReload("2547.032");
        assertFalse(player.getPlayWhenReady());
    }

    @Test public void pausedUserSeekAcrossActivePlanReloadsOnImmediateEofWithoutForcingPlay() throws Exception {
        armPlan();
        player.pause();
        player.handleSeek(0, 2547032, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(2547.032);
        eof();
        assertEquals(2, Native.commands.size());
        assertReload("2547.032");
        assertFalse(player.getPlayWhenReady());
        player.event(MPV_EVENT_START_FILE);
        player.event(MPV_EVENT_FILE_LOADED);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        position(2547.032);
        assertEquals(Player.STATE_READY, player.getPlaybackState());
        assertFalse(player.getPlayWhenReady());
    }

    @Test public void restoreFailedKeepsHardClipOwnershipAndProtectsFollowUpSeek() throws Exception {
        armPlan();
        Native.rejectRestore = true;
        player.handleSeek(0, 2547032, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(2547.032);
        position(2550.000);
        assertFalse(player.canYieldVodQueueEndEvents());
        int writesBefore = Native.writes.size();
        position(2550.500);
        position(2551.000);
        assertEquals(writesBefore, Native.writes.size());
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        assertFalse(Native.writes.contains("loop-file=inf"));
        player.handleSeek(0, 2600000, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(2600.000);
        eof();
        assertReload("2600.000");
    }

    @Test public void reopenPreservesExternalSubtitleIdentityWhenTrackIdsChange() {
        var subA = new MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse("/tmp/ad-sub-a.srt"))
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_SUBRIP).setLabel("A").build();
        var subB = new MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse("/tmp/ad-sub-b.srt"))
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_SUBRIP).setLabel("B").build();
        player.addSubtitle(subA, null);
        player.addSubtitle(subB, null);
        player.eventPropertyNode("track-list",
                "[{\"id\":1,\"type\":\"sub\",\"external\":false}," +
                "{\"id\":2,\"type\":\"sub\",\"external\":true,\"external-filename\":\"/tmp/ad-sub-a.srt\"}," +
                "{\"id\":3,\"type\":\"sub\",\"external\":true,\"external-filename\":\"/tmp/ad-sub-b.srt\"}]");
        player.eventProperty("sid", "auto");
        player.eventProperty("current-tracks/sub/id", "3");
        player.eventProperty("secondary-sid", "2");
        Native.writes.clear();
        Native.commands.clear();
        eof();
        assertReload("317.626");
        player.event(MPV_EVENT_START_FILE);
        player.event(MPV_EVENT_FILE_LOADED);
        // On the replacement file, external subtitle track IDs shift to 4 and 5.
        player.eventPropertyNode("track-list",
                "[{\"id\":1,\"type\":\"sub\",\"external\":false}," +
                "{\"id\":2,\"type\":\"sub\",\"external\":false}," +
                "{\"id\":3,\"type\":\"sub\",\"external\":false}," +
                "{\"id\":4,\"type\":\"sub\",\"external\":true,\"external-filename\":\"/tmp/ad-sub-a.srt\"}," +
                "{\"id\":5,\"type\":\"sub\",\"external\":true,\"external-filename\":\"/tmp/ad-sub-b.srt\"}]");
        assertTrue("primary external subtitle should bind to new id 5: " + Native.writes,
                Native.writes.contains("sid=5"));
        assertTrue("secondary external subtitle should bind to new id 4: " + Native.writes,
                Native.writes.contains("secondary-sid=4"));
        assertFalse("must not write stale raw secondary id 2: " + Native.writes,
                Native.writes.contains("secondary-sid=2"));
    }

    @Test public void actualNativeDurationProtectsShortTailWhenCachedDurationIsStale() {
        player.eventProperty("eof-reached", true);
        assertEquals(List.of("seek", "317.626", "absolute+exact"), Native.commands.get(0));
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        // Cached duration is stale (825507ms), actual native duration is 317.800s (174ms tail).
        Native.durationSeconds = 317.800;
        Native.playbackTimeSeconds = 317.780;
        player.eventProperty("eof-reached", true);
        assertEquals(1, Native.commands.size());
        assertEquals(Player.STATE_ENDED, player.getPlaybackState());
        assertNull(player.getPlayerError());
    }

    @Test public void repeatedCallbacksAfterReopenFailureKeepSingleErrorAndNeverPublishEnded() {
        var errors = new ArrayList<androidx.media3.common.PlaybackException>();
        var states = new ArrayList<Integer>();
        player.addListener(new Player.Listener() {
            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) { errors.add(error); }
            @Override public void onPlaybackStateChanged(int playbackState) { states.add(playbackState); }
        });
        Native.seekResult = -12;
        Native.loadResult = -12;
        player.eventProperty("eof-reached", true);
        ShadowLooper.getShadowMainLooper().idle();
        int stateCountAtFail = states.size();
        player.eventProperty("eof-reached", true);
        eof();
        player.endFile(MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR, -12, "failed");
        player.event(MPV_EVENT_IDLE);
        player.eventProperty("idle-active", true);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        advanceWindow();
        assertEquals(1, errors.size());
        assertFalse(states.contains(Player.STATE_ENDED));
        assertEquals(stateCountAtFail, states.size());
        assertEquals(Player.STATE_IDLE, player.getPlaybackState());
        assertNotNull(player.getPlayerError());
        assertEquals(2, Native.commands.size());
    }

    @Test public void stopAndNewMediaCancelPendingRecoveryAndTimers() {
        player.eventProperty("eof-reached", true);
        player.stop();
        advanceWindow();
        assertEquals(1, Native.commands.size());
        assertNull(player.getPlayerError());
    }

    @Test public void replacementMediaCancelsPendingRecovery() {
        player.eventProperty("eof-reached", true);
        player.setMediaItem(MediaItem.fromUri("http://127.0.0.1:1234/next.m3u8"));
        advanceWindow();
        assertEquals(1, Native.commands.size());
        assertNull(player.getPlayerError());
    }

    @Test public void pauseThenResumeReArmsRecoveryDeadlineWithoutSilentReloadWhilePaused() {
        player.eventProperty("eof-reached", true);
        player.pause();
        advanceWindow();
        assertEquals(1, Native.commands.size());
        assertFalse(player.getPlayWhenReady());
        player.play();
        advanceWindow();
        assertReload("317.626");
        assertEquals(2, Native.commands.size());
    }

    @Test public void terminalAdWithRepeatOneReloadsAtZeroWhenUnloaded() throws Exception {
        clip(298560, 317626, 317626);
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        eof();
        assertEquals(1, Native.commands.size());
        var cmd = Native.commands.get(0);
        assertEquals("loadfile", cmd.get(0));
        assertEquals(URI, cmd.get(1));
        assertEquals(Player.STATE_BUFFERING, player.getPlaybackState());
        player.event(MPV_EVENT_START_FILE);
        player.event(MPV_EVENT_FILE_LOADED);
        player.event(MPV_EVENT_PLAYBACK_RESTART);
        position(0.050);
        position(0.400);
        assertEquals(Player.STATE_READY, player.getPlaybackState());
    }
}
