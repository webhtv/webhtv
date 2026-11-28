package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.playback.PlaybackResult;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class VodPlaybackControllerTest {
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
