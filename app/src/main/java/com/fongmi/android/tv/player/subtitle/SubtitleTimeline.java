package com.fongmi.android.tv.player.subtitle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class SubtitleTimeline {

    private SubtitleTimeline() {
    }

    public record Cue(long startMs, long endMs, String text) {
        private boolean matches(String query) {
            for (int i = 0; i <= text.length() - query.length(); i++) {
                if (text.regionMatches(true, i, query, 0, query.length())) return true;
            }
            return false;
        }
    }

    public record Row(Cue primary, Cue secondary) {
        public Row {
            if (primary == null && secondary == null) throw new IllegalArgumentException("Empty subtitle row");
        }

        public long startMs() {
            return primary != null ? primary.startMs : secondary.startMs;
        }

        public boolean active(long positionMs) {
            return primary != null && primary.startMs <= positionMs && positionMs < primary.endMs
                    || secondary != null && secondary.startMs <= positionMs && positionMs < secondary.endMs;
        }
    }

    public static List<Row> merge(List<Cue> primary, List<Cue> secondary) {
        List<Cue> first = new ArrayList<>(primary);
        List<Cue> second = new ArrayList<>(secondary);
        first.sort(Comparator.comparingLong(Cue::startMs));
        second.sort(Comparator.comparingLong(Cue::startMs));
        List<Row> rows = new ArrayList<>(first.size() + second.size());
        int i = 0;
        int j = 0;
        while (i < first.size() || j < second.size()) {
            Cue a = i < first.size() ? first.get(i) : null;
            Cue b = j < second.size() ? second.get(j) : null;
            if (a == null || b != null && b.startMs < a.startMs) {
                rows.add(new Row(null, b));
                j++;
            } else if (b == null || a.startMs < b.startMs) {
                rows.add(new Row(a, null));
                i++;
            } else {
                rows.add(new Row(a, b));
                i++;
                j++;
            }
        }
        return rows;
    }

    public static List<Row> filter(List<Row> rows, String query) {
        String term = query == null ? "" : query.trim();
        if (term.isEmpty()) return rows;
        List<Row> result = new ArrayList<>();
        for (Row row : rows) {
            if (row.primary != null && row.primary.matches(term)
                    || row.secondary != null && row.secondary.matches(term)) result.add(row);
        }
        return result;
    }

    public static int currentIndex(List<Row> rows, long positionMs) {
        int low = 0;
        int high = rows.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (rows.get(mid).startMs() <= positionMs) low = mid + 1;
            else high = mid;
        }
        // An earlier overlapping cue may outlast the most recent one.
        for (int i = low - 1; i >= 0; i--) {
            if (rows.get(i).active(positionMs)) return i;
        }
        return -1;
    }
}
