package com.fongmi.android.tv.webdav;

import java.io.IOException;
import java.util.*;

import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

public final class SyncMergeKernel {
    private SyncMergeKernel() {}

    public static SortedMap<String, Long> nextClock(Collection<Version> previous, List<Version> current, String actor) throws IOException {
        SortedMap<String, Long> clock = join(previous);
        long counter = clock.getOrDefault(actor, 0L);
        for (Version version : current) counter = Math.max(counter, version.clock.getOrDefault(actor, 0L));
        if (counter == Long.MAX_VALUE) throw new IOException("Sync causal counter limit exceeded");
        clock.put(actor, counter + 1);
        bound(clock.size(), MAX_ACTORS, "causal actors");
        return clock;
    }

    public static List<Version> causalFrontier(List<Version> versions) {
        List<Version> frontier = new ArrayList<>();
        for (Version version : versions) {
            boolean dominated = false;
            for (Version other : versions) {
                if (other != version && WebDavProtocolState.dominates(other.clock, version.clock)) {
                    dominated = true; break;
                }
            }
            if (!dominated) frontier.add(version);
        }
        return frontier;
    }

    private static int compareModifiedAt(long a, long b) {
        if (a > 0 && b <= 0) return 1;
        if (a <= 0 && b > 0) return -1;
        return a > 0 ? Long.compare(a, b) : 0;
    }

    public static int compareVersions(Version a, Version b) {
        int result = Boolean.compare(a.deleted(), b.deleted());
        if (result == 0) result = compareModifiedAt(a.modifiedAt, b.modifiedAt);
        if (result == 0 && !a.deleted()) {
            for (int i = 0; i < HASH_SIZE && result == 0; i++) result = Integer.compare(a.hash[i] & 255, b.hash[i] & 255);
            if (result == 0) result = Boolean.compare(a.file, b.file);
            if (result == 0) result = Long.compare(a.size, b.size);
        }
        return result != 0 ? result : a.id.compareTo(b.id);
    }

    public static SortedMap<String, WebDavJsonMaster.HistoryDeletion> mergeHistoryDeletions(
            Map<String, WebDavJsonMaster.HistoryDeletion> first, Map<String, WebDavJsonMaster.HistoryDeletion> second) throws IOException {
        SortedMap<String, WebDavJsonMaster.HistoryDeletion> merged = new TreeMap<>();
        for (Map<String, WebDavJsonMaster.HistoryDeletion> events : Arrays.asList(first, second)) {
            if (events == null) throw invalid();
            for (Map.Entry<String, WebDavJsonMaster.HistoryDeletion> row : events.entrySet()) {
                WebDavJsonMaster.HistoryDeletion event = row.getValue();
                if (event == null || !Objects.equals(row.getKey(), event.id)) throw invalid();
                WebDavJsonMaster.HistoryDeletion previous = merged.putIfAbsent(row.getKey(), event);
                if (previous != null && !sameHistoryDeletion(previous, event)) throw invalid();
            }
        }
        bound(merged.size(), MAX_ITEMS, "history deletion events");
        return merged;
    }

    public static boolean sameHistoryDeletion(WebDavJsonMaster.HistoryDeletion first, WebDavJsonMaster.HistoryDeletion second) {
        return first != null && second != null && Objects.equals(first.id, second.id) && Objects.equals(first.sourceId, second.sourceId)
                && first.configType == second.configType && Objects.equals(first.scope, second.scope)
                && Objects.equals(first.historyKey, second.historyKey) && Objects.equals(first.siteKey, second.siteKey)
                && Objects.equals(first.vodId, second.vodId) && first.deletedAt == second.deletedAt;
    }

    public static List<Version> merge(List<Version> stored, Version incoming) throws IOException {
        List<Version> combined = new ArrayList<>(stored);
        for (Version v : stored) {
            if (!v.id.equals(incoming.id)) continue;
            if (!sameContent(v, incoming) || !v.clock.equals(incoming.clock) || v.modifiedAt != incoming.modifiedAt)
                throw invalid();
            return causalFrontier(stored);
        }
        combined.add(incoming);
        return causalFrontier(combined);
    }
}
