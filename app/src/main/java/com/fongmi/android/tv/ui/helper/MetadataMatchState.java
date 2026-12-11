package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Search snapshots owned by one match dialog, accessed on the UI thread. */
public final class MetadataMatchState {
    public enum Status { SEARCHING, RESULTS, EMPTY, ERROR }
    public record Snapshot(String query, List<Candidate> results, Status status, long token) {}

    private final Map<Source, Snapshot> sources = new EnumMap<>(Source.class);
    private long sequence;

    public Snapshot get(Source source) { return sources.get(source); }

    public long begin(Source source, String query) {
        long token = ++sequence;
        sources.put(source, new Snapshot(query, List.of(), Status.SEARCHING, token));
        return token;
    }

    public boolean complete(Source source, long token, List<Candidate> results, boolean failed) {
        Snapshot current = sources.get(source);
        if (current == null || current.token() != token || current.status() != Status.SEARCHING) return false;
        List<Candidate> items = failed || results == null ? List.of() : List.copyOf(results);
        Status status = failed ? Status.ERROR : items.isEmpty() ? Status.EMPTY : Status.RESULTS;
        sources.put(source, new Snapshot(current.query(), items, status, token));
        return true;
    }

    public void cancel(Source source) {
        Snapshot current = sources.get(source);
        if (current != null && current.status() == Status.SEARCHING) sources.remove(source);
    }
}
