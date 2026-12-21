package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class MetadataCandidateRankerTest {
    @Test public void allSourcesRankTitleBeforeYearAndRating() {
        for (Source source : Source.values()) {
            Candidate near = candidate(source, 1, "宫心计", 2011, 9.0);
            Candidate exactOld = candidate(source, 2, "宫", 2006, 6.0);
            Candidate exactYear = candidate(source, 3, "宫", 2011, 7.0);
            Candidate unrelated = candidate(source, 4, "甄嬛传", 2011, 10.0);
            assertEquals(List.of(exactYear, exactOld, near, unrelated), rank("宫", 2011,
                    List.of(unrelated, near, exactOld, exactYear)));
        }
    }

    @Test public void nearestKnownYearWinsAndUnknownYearIsLast() {
        for (Source source : Source.values()) {
            Candidate unknown = candidate(source, 1, "同名作品", 0, 10);
            Candidate far = candidate(source, 2, "同名作品", 1998, 9);
            Candidate near = candidate(source, 3, "同名作品", 2023, 6);
            Candidate exact = candidate(source, 4, "同名作品", 2024, 5);
            assertEquals(List.of(exact, near, far, unknown), rank("同名作品", 2024,
                    List.of(unknown, far, near, exact)));
        }
    }

    @Test public void keywordYearWorksWhenSourceYearIsMissing() {
        Candidate old = candidate(Source.BANGUMI, 1, "同名作品", 1999, 9);
        Candidate exact = candidate(Source.BANGUMI, 2, "同名作品", 2024, 6);
        Candidate newer = candidate(Source.BANGUMI, 3, "同名作品", 2025, 8);
        assertEquals(List.of(exact, newer, old), rank("同名作品 2024", 0, List.of(old, newer, exact)));
        assertEquals(List.of(old, exact, newer), rank("同名作品 2024", 1999, List.of(newer, exact, old)));
    }

    @Test public void nativeTraditionalAndPunctuationNormalizationIsReused() {
        Candidate other = candidate(Source.BANGUMI, 1, "庆余年外传", 2024, 9);
        Candidate exact = candidate(Source.BANGUMI, 2, "庆余年", 2019, 7);
        assertEquals(List.of(exact, other), rank("慶·餘年", 2019, List.of(other, exact)));
    }

    @Test public void noYearUsesRecentYearThenRatingAndStableProviderOrder() {
        Candidate old = candidate(Source.DOUBAN, 1, "同名作品", 2020, 10);
        Candidate low = candidate(Source.DOUBAN, 2, "同名作品", 2024, 6);
        Candidate high = candidate(Source.DOUBAN, 3, "同名作品", 2024, 9);
        Candidate tied = candidate(Source.DOUBAN, 4, "同名作品", 2024, 9);
        assertEquals(List.of(high, tied, low, old), rank("同名作品", 0, List.of(old, low, high, tied)));
    }

    @Test public void subtitleYearAndRatingScaleAreRespectedWithoutChangingCandidate() {
        Candidate low = new Candidate(new Identity(Source.BANGUMI, MediaType.TV, "1"),
                "同名作品", 0, "poster-a", "2024-01-01", "summary-a", new Rating(Source.BANGUMI, 4, 5));
        Candidate high = new Candidate(new Identity(Source.BANGUMI, MediaType.TV, "2"),
                "同名作品", 2024, "poster-b", "native subtitle", "summary-b", new Rating(Source.BANGUMI, 9, 10));
        List<Candidate> input = new ArrayList<>(List.of(low, high));
        List<Candidate> ranked = rank("同名作品", 2024, input);
        assertEquals(List.of(high, low), ranked);
        assertEquals(List.of(low, high), input);
        assertSame(high, ranked.get(0));
        assertSame(low, ranked.get(1));
        assertThrows(UnsupportedOperationException.class, () -> ranked.add(low));
    }

    @Test public void sparseAndEmptyResultsRemainSafe() {
        Candidate sparse = new Candidate(new Identity(Source.TMDB, MediaType.UNKNOWN, "1"), "作品", 0, "");
        assertEquals(List.of(), rank("作品", 0, List.of()));
        assertSame(sparse, rank("作品", 0, List.of(sparse)).get(0));
        Candidate unknownRating = new Candidate(new Identity(Source.TMDB, MediaType.TV, "2"), "作品", 0, "", "", "", new Rating(Source.TMDB, 0, 0));
        Candidate rated = candidate(Source.TMDB, 3, "作品", 0, 8);
        assertEquals(List.of(rated, unknownRating, sparse), rank("作品", 0, List.of(unknownRating, sparse, rated)));
    }

    @Test public void dialogRanksEverySourceBeforeCachingAndKeepsRequestGuards() throws Exception {
        Path path = Path.of("src/main/java/com/fongmi/android/tv/ui/dialog/MetadataMatchDialog.java");
        if (!Files.exists(path)) path = Path.of("app").resolve(path);
        String code = Files.readString(path);
        assertTrue(code.contains("MetadataCandidateRanker.rank(request, repository.search(resource, requestedSource, request))"));
        assertTrue(code.contains("state.complete(requestedSource, token, finalResults, searchFailed)"));
        assertTrue(code.contains("source != requestedSource"));
        assertTrue(code.contains("requestedSource == Source.TMDB && applyNativeMatch != null ? MediaType.UNKNOWN"));
    }

    private static List<Candidate> rank(String title, int year, List<Candidate> candidates) {
        return MetadataCandidateRanker.rank(new Query(title, year, MediaType.TV, "zh-CN"), candidates);
    }

    private static Candidate candidate(Source source, int id, String title, int year, double rating) {
        return new Candidate(new Identity(source, MediaType.TV, String.valueOf(id)), title, year,
                "poster-" + id, "", "summary-" + id, new Rating(source, rating, 10));
    }
}
