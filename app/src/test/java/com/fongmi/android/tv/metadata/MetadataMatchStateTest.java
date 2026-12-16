package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.ui.helper.MetadataMatchState;
import com.fongmi.android.tv.ui.helper.MetadataMatchState.Status;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class MetadataMatchStateTest {
    private final MetadataMatchState state = new MetadataMatchState();
    private Candidate candidate(Source source, String title) {
        return new Candidate(new Identity(source, MediaType.MOVIE, "123"), title, 2024, "poster");
    }

    @Test public void roundTripRetainsEachSourcesSearchedQueryResultsAndStatus() {
        for (Source source : Source.values()) {
            String query = source.name();
            long token = state.begin(source, query);
            assertTrue(state.complete(source, token, List.of(candidate(source, query)), false));
        }
        for (Source source : Source.values()) {
            assertEquals(source.name(), state.get(source).query());
            assertEquals(List.of(candidate(source, source.name())), state.get(source).results());
            assertEquals(Status.RESULTS, state.get(source).status());
        }
    }

    @Test public void unsearchedSourceHasNoQueryToOverrideCurrentInput() {
        state.begin(Source.TMDB, "edited title");
        assertNull(state.get(Source.DOUBAN));
        assertNull(state.get(Source.BANGUMI));
    }

    @Test public void explicitSearchReplacesOnlyItsSourceAndRejectsOlderQuery() {
        long first = state.begin(Source.TMDB, "first");
        state.complete(Source.TMDB, first, List.of(candidate(Source.TMDB, "old")), false);
        long other = state.begin(Source.DOUBAN, "douban");
        state.complete(Source.DOUBAN, other, List.of(candidate(Source.DOUBAN, "other")), false);
        long next = state.begin(Source.TMDB, "replacement");
        assertEquals("replacement", state.get(Source.TMDB).query());
        assertEquals(Status.SEARCHING, state.get(Source.TMDB).status());
        assertTrue(state.get(Source.TMDB).results().isEmpty());
        assertFalse(state.complete(Source.TMDB, first, List.of(candidate(Source.TMDB, "stale")), false));
        assertTrue(state.complete(Source.TMDB, next, List.of(candidate(Source.TMDB, "new")), false));
        assertEquals("other", state.get(Source.DOUBAN).results().get(0).title());
    }

    @Test public void backgroundCompletionCannotChangeAnotherSourcesQueryOrStatus() {
        long tmdb = state.begin(Source.TMDB, "tmdb");
        long douban = state.begin(Source.DOUBAN, "douban");
        assertTrue(state.complete(Source.TMDB, tmdb, List.of(candidate(Source.TMDB, "movie")), false));
        assertEquals("douban", state.get(Source.DOUBAN).query());
        assertEquals(Status.SEARCHING, state.get(Source.DOUBAN).status());
        assertFalse(state.complete(Source.DOUBAN, tmdb, List.of(), false));
        assertTrue(state.complete(Source.DOUBAN, douban, List.of(), false));
    }

    @Test public void completedEmptyAndErrorStatesRemainDistinctAndRetainQueries() {
        long empty = state.begin(Source.TMDB, "no match");
        state.complete(Source.TMDB, empty, List.of(), false);
        long error = state.begin(Source.DOUBAN, "failed query");
        state.complete(Source.DOUBAN, error, List.of(), true);
        assertEquals(Status.EMPTY, state.get(Source.TMDB).status());
        assertEquals("no match", state.get(Source.TMDB).query());
        assertEquals(Status.ERROR, state.get(Source.DOUBAN).status());
        assertEquals("failed query", state.get(Source.DOUBAN).query());
    }

    @Test public void cancellationRejectsLateCompletionEvenAfterNewSearch() {
        long old = state.begin(Source.TMDB, "old");
        state.cancel(Source.TMDB);
        assertFalse(state.complete(Source.TMDB, old, List.of(candidate(Source.TMDB, "late")), false));
        long next = state.begin(Source.TMDB, "next");
        assertFalse(state.complete(Source.TMDB, old, List.of(), true));
        assertEquals(Status.SEARCHING, state.get(Source.TMDB).status());
        assertTrue(state.complete(Source.TMDB, next, List.of(), false));
        state.cancel(Source.TMDB);
        assertEquals(Status.EMPTY, state.get(Source.TMDB).status());
    }

    @Test public void completionCopiesResultsAndCannotBeAppliedTwice() {
        long token = state.begin(Source.BANGUMI, "anime");
        List<Candidate> results = new ArrayList<>(List.of(candidate(Source.BANGUMI, "anime")));
        assertTrue(state.complete(Source.BANGUMI, token, results, false));
        results.clear();
        assertEquals(1, state.get(Source.BANGUMI).results().size());
        assertFalse(state.complete(Source.BANGUMI, token, List.of(), true));
    }
}
