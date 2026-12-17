package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.github.catvod.utils.Trans;

import java.util.List;
import java.util.function.Consumer;

/** Coordinates foreground VOD request delivery and selection. */
public final class VodPlaybackController {
    public record ExplicitEpisodeMatch(Flag flag, Episode episode) {}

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

    public static void restoreTorrentSelection(List<Flag> flags, Flag preferred, String playId) {
        if (flags.isEmpty() || !TorrentUrl.match(playId)) return;
        Flag line = resolvePreferredFlag(flags, preferred);
        if (restoreTorrent(line, playId) != null) return;
        for (Flag flag : flags) if (flag != line && restoreTorrent(flag, playId) != null) return;
    }

    public static Episode restoreTorrent(Flag flag, String saved) {
        if (flag == null || saved == null || !saved.regionMatches(true, 0, "magnet://", 0, 9)) return null;
        List<Episode> episodes = flag.getEpisodes();
        for (int i = 0; i < episodes.size(); i++) {
            Episode episode = episodes.get(i);
            if (saved.equals(episode.getUrl())) return episode;
            String restored = TorrentUrl.restore(saved, episode.getUrl());
            if (restored == null) continue;
            Episode selected = Episode.create(episode.getName(), episode.getDesc(), restored);
            episodes.set(i, selected);
            return selected;
        }
        return null;
    }

    public static Episode applyTorrentFiles(Flag flag, Result result, boolean reverse) {
        List<Episode> files = result.getResolvedEpisodes();
        if (flag == null || files.isEmpty()) return null;
        List<Episode> line = flag.getEpisodes();
        String id = TorrentUrl.original(files.get(0).getUrl());
        int position = -1;
        for (int i = 0; i < line.size(); i++) {
            Episode item = line.get(i);
            if (item.isSelected() && id.equals(TorrentUrl.original(item.getUrl()))) {
                position = i;
                break;
            }
        }
        if (position < 0) return null;
        while (position > 0 && belongs(line.get(position - 1), id)) position--;
        int end = position + 1;
        while (end < line.size() && belongs(line.get(end), id)) end++;
        Episode selected = files.stream().filter(Episode::isSelected).findFirst().orElseThrow();
        line.subList(position, end).clear();
        for (Episode file : files) {
            line.add(position, file);
            if (!reverse) position++;
        }
        flag.toggle(true, selected);
        return selected;
    }

    private static boolean belongs(Episode episode, String id) {
        return TorrentUrl.match(episode.getUrl()) && id.equals(TorrentUrl.original(episode.getUrl()));
    }

    public static ExplicitEpisodeMatch resolveExplicitEpisode(List<Flag> flags, Flag preferredFlag, String playId) {
        if (flags == null || flags.isEmpty() || playId == null || playId.isEmpty()) return null;
        Flag preferred = resolvePreferredFlag(flags, preferredFlag);
        ExplicitEpisodeMatch exact = findPlayId(flags, preferred, playId, true);
        if (exact != null) return exact;
        return findPlayId(flags, preferred, Trans.s2t(playId), false);
    }

    private static Flag resolvePreferredFlag(List<Flag> flags, Flag preferredFlag) {
        if (preferredFlag != null) {
            for (Flag flag : flags) if (flag != null && flag.equals(preferredFlag)) return flag;
        }
        return flags.get(0);
    }

    private static ExplicitEpisodeMatch findPlayId(List<Flag> flags, Flag preferred, String value, boolean matchId) {
        ExplicitEpisodeMatch hit = matchPlayId(preferred, value, matchId);
        if (hit != null) return hit;
        for (Flag flag : flags) {
            if (flag == preferred) continue;
            hit = matchPlayId(flag, value, matchId);
            if (hit != null) return hit;
        }
        return null;
    }

    private static ExplicitEpisodeMatch matchPlayId(Flag flag, String value, boolean matchId) {
        if (flag == null || value == null || value.isEmpty()) return null;
        Episode episode = matchId
                ? flag.getEpisodes().stream().filter(item -> value.equals(item.getUrl())).findFirst().orElse(null)
                : flag.findByName(value);
        return episode == null ? null : new ExplicitEpisodeMatch(flag, episode);
    }

    public static boolean matchesHistoryEpisode(History history, Episode episode, boolean matchById) {
        if (history == null || episode == null) return false;
        if (TorrentUrl.match(episode.getUrl())) return TorrentUrl.sameHistory(history.getEpisodeUrl(), episode.getUrl());
        if (matchById) return !episode.getUrl().isEmpty() && episode.getUrl().equals(history.getEpisodeUrl());
        return episode.matchesName(history.getEpisode());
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
