package com.fongmi.android.tv.playback.vod;

import java.util.Objects;

/** Holds at most one short-lived result, owned by the current playback page. */
public final class NextEpisodeResolution<T> {
    private static final long WINDOW_MS = 32_000;
    private static final long MAX_AGE_MS = 30_000;

    public record Key(String title, String site, String line, String flag, String episode) {}

    private record Entry<T>(Key key, T value, long at) {}

    private Entry<T> entry;

    public void publish(Key key, T value, long now) {
        entry = new Entry<>(Objects.requireNonNull(key), Objects.requireNonNull(value), now);
    }

    public T take(Key key, long now) {
        Entry<T> previous = entry;
        clear();
        if (previous == null || !previous.key().equals(key) || now < previous.at()
                || now - previous.at() > MAX_AGE_MS) return null;
        return previous.value();
    }

    public void clear() { entry = null; }

    public static boolean withinWindow(long position, long duration, float speed) {
        return position >= 0 && duration > position && Float.isFinite(speed) && speed > 0
                && (duration - position) <= WINDOW_MS * speed;
    }
}
