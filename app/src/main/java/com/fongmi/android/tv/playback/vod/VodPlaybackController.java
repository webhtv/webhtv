package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.playback.PlaybackResult;

import java.util.List;
import java.util.function.Consumer;

/** Coordinates foreground VOD request delivery and selection. */
public final class VodPlaybackController {
    private VodPlayRequest pending;

    public static int episodeOffset(boolean next, boolean reversePlayback) {
        return next != reversePlayback ? 1 : -1;
    }

    public static int selectedEpisodePosition(List<Episode> episodes) {
        for (int i = 0; i < episodes.size(); i++) if (episodes.get(i).isSelected()) return i;
        return 0;
    }

    public static List<Episode> navigationEpisodes(List<Episode> displayed, List<Episode> line, boolean useDisplayed) {
        return useDisplayed || line == null ? displayed : line;
    }

    public static Episode relativeEpisode(List<Episode> episodes, int offset) {
        if (episodes.isEmpty()) return null;
        int position = selectedEpisodePosition(episodes) + offset;
        return episodes.get(Math.max(0, Math.min(position, episodes.size() - 1)));
    }

    public void requestPlayer(VodPlayRequest request) {
        pending = request;
    }

    public boolean applyPlayback(PlaybackResult<VodPlayRequest> playback, Consumer<Result> apply) {
        if (pending == null || playback.request() != pending) return false;
        pending = null;
        apply.accept(playback.result());
        return true;
    }

    public static void applyPlaybackDetails(Result result, Consumer<Vod> apply) {
        if (result == null || result.getList().isEmpty() || result.getList().get(0) == null) return;
        apply.accept(result.getList().get(0));
    }

    public void invalidate() {
        pending = null;
    }
}
