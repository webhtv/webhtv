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
        T previous = peek(key, now);
        clear();
        return previous;
    }

    public T peek(Key key, long now) {
        Entry<T> previous = entry;
        if (previous == null || !previous.key().equals(key) || !isFresh(previous.at(), now)) return null;
        return previous.value();
    }

    public static boolean isFresh(long readyAt, long now) { return now >= readyAt && now - readyAt <= MAX_AGE_MS; }

    public void clear() { entry = null; }

    public static boolean withinWindow(long position, long duration, float speed) {
        return position >= 0 && duration > position && Float.isFinite(speed) && speed > 0
                && (duration - position) <= WINDOW_MS * speed;
    }
}
