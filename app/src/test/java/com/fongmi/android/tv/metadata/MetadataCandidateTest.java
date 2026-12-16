package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import org.junit.Test;
import static org.junit.Assert.*;

public class MetadataCandidateTest {
    private final Identity identity = new Identity(Source.TMDB, MediaType.TV, "7");

    @Test public void existingConstructorKeepsEmptyOptionalCardDetails() {
        Candidate value = new Candidate(identity, "Title", 2024, "poster");
        assertEquals(identity, value.identity());
        assertEquals("", value.subtitle());
        assertEquals("", value.overview());
        assertNull(value.rating());
    }

    @Test public void richerSearchResultRetainsAndNormalizesCardDetails() {
        Rating rating = new Rating(Source.TMDB, 8.2, 10);
        Candidate value = new Candidate(identity, " Title ", 2024, " poster ",
                " 2024 · 剧集 ", " Summary ", rating);
        assertEquals("Title", value.title());
        assertEquals("poster", value.poster());
        assertEquals("2024 · 剧集", value.subtitle());
        assertEquals("Summary", value.overview());
        assertEquals(rating, value.rating());
    }

    @Test public void absentOptionalTextIsSafeForSparseSources() {
        Candidate value = new Candidate(identity, "Title", 0, null, null, null, null);
        assertEquals("", value.poster());
        assertEquals("", value.subtitle());
        assertEquals("", value.overview());
        assertNull(value.rating());
    }
}
