package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.playback.PlaybackResult;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class VodPlaybackControllerTest {
    @Test
    public void nextUsesTheDisplayedQueueForAudioOrMissingLineOnly() {
        var first = new Episode();
        var current = selectedEpisode();
        var last = new Episode();
        var displayed = List.of(first, current, last);
        var line = List.of(last, current, first);
        int next = VodPlaybackController.episodeOffset(true, false);

        assertSame(last, VodPlaybackController.relativeEpisode(VodPlaybackController.navigationEpisodes(displayed, null, false), next));
        assertSame(last, VodPlaybackController.relativeEpisode(VodPlaybackController.navigationEpisodes(displayed, line, true), next));
        assertSame(first, VodPlaybackController.relativeEpisode(VodPlaybackController.navigationEpisodes(displayed, line, false), next));
        assertNull(VodPlaybackController.relativeEpisode(VodPlaybackController.navigationEpisodes(displayed, List.of(), false), next));
    }

    @Test
    public void reversedTvNextKeepsTheSelectedItemAtTheDisplayedBoundary() {
        var last = selectedEpisode();
        var current = new Episode();
        var first = new Episode();
        var displayed = List.of(last, current, first);
        assertSame(last, VodPlaybackController.relativeEpisode(displayed, VodPlaybackController.episodeOffset(true, true)));
    }

    @Test
    public void nextAndPreviousFollowPlaybackDirectionInTheSuppliedOrder() {
        var first = new Episode();
        var current = selectedEpisode();
        var last = new Episode();
        var list = List.of(first, current, last);

        assertSame(last, VodPlaybackController.relativeEpisode(list, VodPlaybackController.episodeOffset(true, false)));
        assertSame(first, VodPlaybackController.relativeEpisode(list, VodPlaybackController.episodeOffset(false, false)));
        assertSame(first, VodPlaybackController.relativeEpisode(list, VodPlaybackController.episodeOffset(true, true)));
        assertSame(last, VodPlaybackController.relativeEpisode(list, VodPlaybackController.episodeOffset(false, true)));
    }

    @Test
    public void reversingTheDisplayOrderDoesNotImplicitlyReversePlaybackAgain() {
        var first = new Episode();
        var current = selectedEpisode();
        var last = new Episode();
        var reversedDisplay = List.of(last, current, first);

        assertSame(first, VodPlaybackController.relativeEpisode(reversedDisplay, VodPlaybackController.episodeOffset(true, false)));
        assertSame(last, VodPlaybackController.relativeEpisode(reversedDisplay, VodPlaybackController.episodeOffset(true, true)));
        assertSame(first, VodPlaybackController.relativeEpisode(reversedDisplay, VodPlaybackController.episodeOffset(false, true)));
    }

    @Test
    public void boundsKeepTheCurrentEpisodeAndEmptyListsHaveNoTarget() {
        var first = selectedEpisode();
        var second = new Episode();
        assertNull(VodPlaybackController.relativeEpisode(List.of(), 1));
        assertNull(VodPlaybackController.relativeEpisode(List.of(), -1));
        assertSame(first, VodPlaybackController.relativeEpisode(List.of(first), 1));
        assertSame(first, VodPlaybackController.relativeEpisode(List.of(first, second), -1));

        first.setSelected(false);
        second.setSelected(true);
        assertSame(second, VodPlaybackController.relativeEpisode(List.of(first, second), 1));
    }

    @Test
    public void noSelectionFallsBackToTheFirstPositionAndFirstSelectedWins() {
        var first = new Episode();
        var second = new Episode();
        var third = new Episode();
        var list = List.of(first, second, third);
        assertEquals(0, VodPlaybackController.selectedEpisodePosition(list));
        assertEquals(0, VodPlaybackController.selectedEpisodePosition(List.of()));
        assertSame(second, VodPlaybackController.relativeEpisode(list, 1));

        second.setSelected(true);
        third.setSelected(true);
        assertEquals(1, VodPlaybackController.selectedEpisodePosition(list));
        assertSame(first, VodPlaybackController.relativeEpisode(list, -1));
    }

    @Test
    public void playbackDetailsIgnoreNullAndEmptyResults() {
        var applied = new ArrayList<Vod>();
        VodPlaybackController.applyPlaybackDetails(null, applied::add);
        VodPlaybackController.applyPlaybackDetails(new Result(), applied::add);
        var result = new Result();
        result.setList(List.of());
        VodPlaybackController.applyPlaybackDetails(result, applied::add);
        assertTrue(applied.isEmpty());
    }

    @Test
    public void nullFirstDetailDoesNotApplyOrScanAhead() {
        var result = new Result();
        result.setList(java.util.Arrays.asList(null, new Vod()));
        var applied = new ArrayList<Vod>();
        VodPlaybackController.applyPlaybackDetails(result, applied::add);
        assertTrue(applied.isEmpty());
    }

    @Test
    public void playbackDetailsApplyOnlyTheFirstReturnedObject() {
        var first = new Vod();
        var second = new Vod();
        var result = new Result();
        result.setList(List.of(first, second));
        var applied = new ArrayList<Vod>();
        VodPlaybackController.applyPlaybackDetails(result, applied::add);
        assertEquals(1, applied.size());
        assertSame(first, applied.get(0));
    }

    @Test
    public void staleDuplicateAndInvalidatedRequestsCannotApplyDetails() {
        var controller = new VodPlaybackController();
        var first = VodPlayRequest.create("site", "line", "episode");
        var latest = VodPlayRequest.create("site", "line", "episode");
        var detail = new Vod();
        var result = new Result();
        result.setList(List.of(detail));
        var applied = new ArrayList<Vod>();
        java.util.function.Consumer<Result> apply = accepted -> VodPlaybackController.applyPlaybackDetails(accepted, applied::add);
        controller.requestPlayer(first);
        controller.requestPlayer(latest);
        assertFalse(controller.applyPlayback(new PlaybackResult<>(first, result), apply));
        assertTrue(applied.isEmpty());
        assertTrue(controller.applyPlayback(new PlaybackResult<>(latest, result), apply));
        assertFalse(controller.applyPlayback(new PlaybackResult<>(latest, result), apply));
        controller.requestPlayer(first);
        controller.invalidate();
        assertFalse(controller.applyPlayback(new PlaybackResult<>(first, result), apply));
        assertEquals(1, applied.size());
        assertSame(detail, applied.get(0));
    }

    private static Episode selectedEpisode() {
        var episode = new Episode();
        episode.setSelected(true);
        return episode;
    }

    @Test
    public void repeatedEpisodeDoesNotAcceptTheEarlierQueuedResult() {
        var controller = new VodPlaybackController();
        var applied = new ArrayList<Result>();
        var first = VodPlayRequest.create("site", "line", "episode");
        var second = VodPlayRequest.create("site", "line", "episode");
        var old = new Result();
        var latest = new Result();

        controller.requestPlayer(first);
        Runnable queuedOldResult = () -> assertFalse(controller.applyPlayback(new PlaybackResult<>(first, old), applied::add));
        controller.requestPlayer(second);
        queuedOldResult.run();
        assertTrue(controller.applyPlayback(new PlaybackResult<>(second, latest), applied::add));
        assertFalse(controller.applyPlayback(new PlaybackResult<>(second, old), applied::add));
        assertEquals(List.of(latest), applied);
    }

    @Test
    public void replacingThePageRejectsResponsesUntilAnotherRequestStarts() {
        var controller = new VodPlaybackController();
        var applied = new ArrayList<Result>();
        var first = VodPlayRequest.create("site-a", "line", "episode");
        var next = VodPlayRequest.create("site-b", "line", "episode");
        var current = new Result();

        controller.requestPlayer(first);
        controller.invalidate();
        assertFalse(controller.applyPlayback(new PlaybackResult<>(first, new Result()), applied::add));
        controller.requestPlayer(next);
        assertTrue(controller.applyPlayback(new PlaybackResult<>(next, current), applied::add));
        assertEquals(List.of(current), applied);
    }
}
