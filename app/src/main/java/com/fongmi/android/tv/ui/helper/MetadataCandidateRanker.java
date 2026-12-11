package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class MetadataCandidateRanker {
    private MetadataCandidateRanker() {}

    public static List<Candidate> rank(Query query, List<Candidate> candidates) {
        if (candidates.size() < 2) return List.copyOf(candidates);
        List<TmdbItem> items = new ArrayList<>();
        Map<TmdbItem, Candidate> originals = new IdentityHashMap<>();
        for (Candidate candidate : candidates) {
            String year = candidate.year() > 0 ? String.valueOf(candidate.year()) : candidate.subtitle();
            double rating = candidate.rating() == null || candidate.rating().scale() <= 0
                    ? 0 : candidate.rating().value() * 10 / candidate.rating().scale();
            TmdbItem item = new TmdbItem(0, "", candidate.title(), year, "", "", "", "", rating);
            items.add(item);
            originals.put(item, candidate);
        }
        TmdbMatcher matcher = new TmdbMatcher(null, new TmdbConfig());
        if (query.year() > 0) matcher.sortSearchResults(items, query.title(), query.year());
        else matcher.sortSearchResults(items, query.title());
        List<Candidate> ranked = new ArrayList<>();
        for (TmdbItem item : items) ranked.add(originals.get(item));
        return List.copyOf(ranked);
    }
}
