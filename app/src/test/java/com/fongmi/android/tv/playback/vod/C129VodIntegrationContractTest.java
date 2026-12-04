package com.fongmi.android.tv.playback.vod;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class C129VodIntegrationContractTest {
    @Test
    public void mobileForegroundRetainsPlaybackOwnershipAndInitialPosition() throws Exception {
        String source = activity("mobile");
        String player = between(source, "private void setPlayer(Result result)", "private boolean redirectToAudioIfNeeded(");
        String request = between(source, "private void getPlayer(Flag flag, Episode episode, SiteApi.PreparedVodPlayer prepared)", "private void publishPluginEpisodeContext(");
        assertTrue(player.contains("startPlayer(getPlaybackKey(), result, isUseParse(), getSite().getTimeout(), buildMetadata(), mInitialPlaybackPosition)"));
        assertTrue(request.contains("mViewModel.playerContent(getKey(), playFlag, episode.getUrl(), applyHistoryPlayerKernel(), prepared)"));
    }

    @Test
    public void speculativeQueueCannotEnterOriginOrAnOwnedLocalShortDramaQueue() throws Exception {
        for (String mode : new String[]{"mobile", "leanback"}) {
            String source = activity(mode);
            String admission = between(source, "private NextEpisodePreload.Target nextEpisodePreloadTarget()",
                    "private NextEpisodePreload.Target logicalVodQueueTarget()");
            assertTrue(mode, admission.contains("isOriginSession() || mShortDramaQueueSessionActive"));
            assertTrue(mode, admission.indexOf("isOriginSession()") < admission.indexOf("return logicalVodQueueTarget()"));
        }
    }

    @Test
    public void mobileQueueUsesTheSameDirectionAsLegacyAutoAdvance() throws Exception {
        String queue = between(activity("mobile"), "private NextEpisodePreload.Target logicalVodQueueTarget()",
                "private void invalidateVodRequests()");
        assertEquals(5, queue.split(java.util.regex.Pattern.quote(
                "getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1)"), -1).length);
        assertEquals(-1, VodPlaybackController.episodeOffset(true, true));
        assertEquals(1, VodPlaybackController.episodeOffset(true, false));
    }

    @Test
    public void commentOnlyGuardsCannotSatisfyContractsAndLiteralsArePreserved() {
        assertFalse(stripComments("// isOriginSession() || mShortDramaQueueSessionActive\nvoid f() {}")
                .contains("isOriginSession()"));
        assertFalse(stripComments("/* startPlayer(getPlaybackKey(), result); */ void f() {}")
                .contains("startPlayer("));
        String literal = "String url = \"https://host/path/*literal*/\"; char quote = '\\''; // hidden";
        String clean = stripComments(literal);
        assertTrue(clean.contains("https://host/path/*literal*/"));
        assertTrue(clean.contains("char quote = '\\'';"));
        assertFalse(clean.contains("hidden"));
    }

    private static String stripComments(String source) {
        StringBuilder result = new StringBuilder();
        char quote = 0;
        boolean escaped = false;
        for (int index = 0; index < source.length(); index++) {
            char value = source.charAt(index);
            char next = index + 1 < source.length() ? source.charAt(index + 1) : 0;
            if (quote != 0) {
                result.append(value);
                if (escaped) escaped = false;
                else if (value == '\\') escaped = true;
                else if (value == quote) quote = 0;
            } else if (value == '"' || value == '\'') {
                quote = value;
                result.append(value);
            } else if (value == '/' && next == '/') {
                while (index + 1 < source.length() && source.charAt(index + 1) != '\n') index++;
                result.append(' ');
            } else if (value == '/' && next == '*') {
                index += 2;
                while (index < source.length() && !(source.charAt(index) == '*'
                        && index + 1 < source.length() && source.charAt(index + 1) == '/')) {
                    if (source.charAt(index) == '\n') result.append('\n');
                    index++;
                }
                index++;
                result.append(' ');
            } else result.append(value);
        }
        return result.toString();
    }

    @Test
    public void savedSuccessorRefusesNativeZeroStartInBothFlavors() throws Exception {
        for (String mode : new String[]{"mobile", "leanback"}) {
            String target = between(activity(mode), "private NextEpisodePreload.Target logicalVodQueueTarget()",
                    "private void updateNextEpisodePreload()");
            assertTrue(mode, target.contains("hasShortDramaStoredPosition(next)"));
            assertTrue(mode, target.indexOf("hasShortDramaStoredPosition(next)") < target.indexOf("new NextEpisodePreload.Target"));
        }
    }

    @Test
    public void predecessorSavesCapturedProgressBeforeReplacingHistoryInBothFlavors() throws Exception {
        for (String mode : new String[]{"mobile", "leanback"}) {
            String predecessor = between(activity(mode), "private void saveVodQueuePredecessor(", "private void applyVodEpisodeQueue(");
            String save = "saveShortDramaEpisodeProgress(getEpisode(), cutover.predecessorPosition(), cutover.predecessorDuration())";
            assertTrue(mode, predecessor.contains(save));
            assertTrue(mode, predecessor.indexOf("if (!Setting.isIncognito())") < predecessor.indexOf(save));
            assertTrue(mode, predecessor.indexOf(save) < predecessor.indexOf("saveHistorySnapshot(false)"));
        }
    }

    @Test
    public void startupAndPreparedSourcesRetainAdblockOutsideTransportValidation() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.isDirectory(root.resolve("src"))) root = root.resolve("app");
        String factory = stripComments(Files.readString(root.resolve("src/main/java/com/fongmi/android/tv/player/exo/MediaSourceFactory.java")));
        String startup = between(factory, "private MediaSource createPlaybackSourceWithStartupCache(",
                "static DataSource.Factory createPlaybackCacheDataSource(");
        assertTrue(startup.contains("new ExoHlsAdblockDataSource.Factory(cache)"));
        assertTrue(startup.contains("new PlaybackBytePositionDataSource.Factory(adblock)"));
        assertTrue(startup.contains("checkPreparedDataSpec(spec)"));
        assertTrue(startup.indexOf("checkPreparedDataSpec(spec)") < startup.indexOf("new ExoHlsAdblockDataSource.Factory(cache)"));
    }

    private static String activity(String mode) throws Exception {
        Path root = Path.of(System.getProperty("user.dir"));
        if (!Files.isDirectory(root.resolve("src"))) root = root.resolve("app");
        return stripComments(Files.readString(root.resolve("src/" + mode + "/java/com/fongmi/android/tv/ui/activity/VideoActivity.java")));
    }

    private static String between(String text, String start, String end) {
        int first = text.indexOf(start);
        int last = text.indexOf(end, first);
        assertTrue(start, first >= 0 && last > first);
        return text.substring(first, last);
    }
}
