package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Vod;

import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/** A single foreground click. Only the main thread adds and consumes candidates. */
public final class VodDetailRecovery {
    private static final int MAX_DETAILS = 3;
    private record Identity(String site, String id) {}

    private final String title;
    private final String year;
    private final ArrayDeque<Vod> pending = new ArrayDeque<>();
    private final Set<Identity> seen = new HashSet<>();
    private int attempts;

    public VodDetailRecovery(String title, String year, String site, String id) {
        this.title = title.trim();
        this.year = year.trim();
        seen.add(new Identity(site, id));
    }

    public boolean matches(Vod item) {
        if (item == null || item.isAction() || item.isFolder() || title.isEmpty()) return false;
        if (!title.equals(item.getName().trim())) return false;
        String other = item.getYear().trim();
        return year.isEmpty() || other.isEmpty() || year.equals(other);
    }

    public static boolean canSearch(boolean auto, boolean changeable, String title, String playId, String mark) {
        return auto && changeable && !title.trim().isEmpty() && playId.isEmpty() && mark.isEmpty();
    }

    public boolean accepts(Vod candidate, Vod detail) {
        if (!matches(detail)) return false;
        String expected = candidate.getYear().trim();
        String actual = detail.getYear().trim();
        return (expected.isEmpty() || actual.isEmpty() || expected.equals(actual))
                && prepareMedia(detail);
    }

    public boolean offer(Vod item) {
        if (pending.size() + attempts >= MAX_DETAILS || !matches(item)) return false;
        if (item.getSiteKey().isEmpty() || item.getId().isEmpty() || !item.getPlayId().isEmpty()) return false;
        if (!seen.add(new Identity(item.getSiteKey(), item.getId()))) return false;
        return pending.offer(item);
    }

    public Vod next() {
        Vod next = pending.poll();
        if (next != null) attempts++;
        return next;
    }

    public boolean exhausted() {
        return attempts >= MAX_DETAILS;
    }

    // Only normalize ordinary VOD. Explicit selections must keep their original indices.
    public static boolean prepareMedia(Vod item) {
        if (item == null) return false;
        var playable = new java.util.ArrayList<Flag>();
        for (Flag flag : item.getFlags()) {
            if (flag == null || flag.getEpisodes() == null) continue;
            flag.getEpisodes().removeIf(episode -> episode == null || episode.getUrl().trim().isEmpty());
            if (!flag.getEpisodes().isEmpty()) playable.add(flag);
        }
        if (playable.size() != item.getFlags().size()) item.setFlags(playable);
        return !playable.isEmpty();
    }

    public static boolean isCodecSurfaceFailure(Throwable error) {
        for (int depth = 0; error != null && depth < 12; depth++, error = error.getCause()) {
            if (!(error instanceof IllegalArgumentException)) continue;
            for (StackTraceElement frame : error.getStackTrace()) {
                if (!"android.media.MediaCodec".equals(frame.getClassName())) continue;
                String method = frame.getMethodName();
                if ("native_setSurface".equals(method) || "setOutputSurface".equals(method)) return true;
            }
        }
        return false;
    }

    public static boolean isDns(Throwable error) {
        for (int depth = 0; error != null && depth < 12; depth++, error = error.getCause()) {
            if (error instanceof UnknownHostException || isDns(error.getMessage())) return true;
        }
        return false;
    }

    public static boolean isDns(String message) {
        return message != null && (message.contains("NameResolutionError")
                || message.contains("UnknownHostException") || message.contains("Failed to resolve")
                || message.contains("Unable to resolve host"));
    }
}
