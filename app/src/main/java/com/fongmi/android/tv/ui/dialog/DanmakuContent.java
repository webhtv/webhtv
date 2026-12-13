package com.fongmi.android.tv.ui.dialog;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.ui.danmaku.Danmaku;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class DanmakuContent {

    private DanmakuContent() {
    }

    public static final class Owner {

        @Nullable private final Object player;
        @Nullable private final String key;
        @Nullable private final String url;
        @Nullable private final List<Danmaku> snapshot;
        @Nullable private final String trace;

        public Owner(@Nullable Object player, @Nullable String key, @Nullable String url, @Nullable List<Danmaku> snapshot) {
            this(player, key, url, snapshot, null);
        }

        public Owner(@Nullable Object player, @Nullable String key, @Nullable String url, @Nullable List<Danmaku> snapshot, @Nullable String trace) {
            this.player = player;
            this.key = key;
            this.url = url;
            this.snapshot = snapshot;
            this.trace = trace;
        }

        public boolean matches(@Nullable Object player, @Nullable String key, @Nullable String url, @Nullable List<Danmaku> snapshot) {
            return matches(player, key, url, snapshot, null);
        }

        public boolean matches(@Nullable Object player, @Nullable String key, @Nullable String url, @Nullable List<Danmaku> snapshot, @Nullable String trace) {
            return this.player == player
                    && Objects.equals(this.key, key)
                    && Objects.equals(this.url, url)
                    && sameItems(this.snapshot, snapshot)
                    && Objects.equals(this.trace, trace);
        }
    }

    public static boolean sameItems(@Nullable List<Danmaku> first, @Nullable List<Danmaku> second) {
        if (first == second) return true;
        if (first == null || second == null || first.size() != second.size()) return false;
        for (int i = 0; i < first.size(); i++) if (first.get(i) != second.get(i)) return false;
        return true;
    }

    @NonNull
    public static List<Danmaku> filter(@Nullable List<Danmaku> source, @Nullable String keyword) {
        if (source == null || source.isEmpty()) return List.of();
        String query = keyword == null ? "" : keyword.trim();
        List<Danmaku> result = new ArrayList<>(source.size());
        for (Danmaku item : source) {
            if (item == null || item.text == null || item.text.isEmpty()) continue;
            if (query.isEmpty() || containsIgnoreCase(item.text, query)) result.add(item);
        }
        result.sort(Danmaku.BY_TIME);
        return result;
    }

    public static long seekPosition(long itemTimeMs, long timeOffsetMs, long durationMs) {
        long shifted = saturatingAdd(itemTimeMs, timeOffsetMs);
        if (shifted <= 0L) return 0L;
        if (durationMs > 0L && shifted > durationMs) return durationMs;
        return shifted;
    }

    public static int currentIndex(@Nullable List<Danmaku> items, long positionMs, long timeOffsetMs) {
        if (items == null || items.isEmpty()) return -1;
        int low = 0;
        int high = items.size() - 1;
        int found = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            long shifted = saturatingAdd(items.get(mid).timeMs, timeOffsetMs);
            if (shifted <= positionMs) {
                found = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return found;
    }

    public static String formatTime(long timeMs) {
        long clamped = Math.max(0L, timeMs);
        long totalSeconds = clamped / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds / 60L) % 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    public static int indexOfIgnoreCase(@Nullable String text, @Nullable String query, int fromIndex) {
        if (text == null || query == null || query.isEmpty()) return -1;
        int limit = text.length() - query.length();
        for (int i = Math.max(0, fromIndex); i <= limit; i++) {
            if (text.regionMatches(true, i, query, 0, query.length())) return i;
        }
        return -1;
    }

    private static boolean containsIgnoreCase(String text, String query) {
        return indexOfIgnoreCase(text, query, 0) >= 0;
    }

    private static long saturatingAdd(long a, long b) {
        long sum = a + b;
        if (((a ^ sum) & (b ^ sum)) < 0L) return b >= 0L ? Long.MAX_VALUE : Long.MIN_VALUE;
        return sum;
    }
}
