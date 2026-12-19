package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Availability;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;

import org.junit.Test;

import java.io.IOException;
import java.time.Clock;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MetadataRepositoryTest {
    private static final Resource ONE = new Resource("config-a", "movie", "1001");
    private static final Resource TWO = new Resource("config-b", "movie", "1001");
    private static final Query QUERY = new Query("Shared title", 2022, MediaType.TV, "zh-CN");
    private static final DetailMetadata RAW = metadata("Raw title", "Raw summary", "");
    private static final DetailMetadata TMDB = metadata("TMDB title", "", "TMDB cast");
    private final Fixture douban = new Fixture(Source.DOUBAN);
    private final Fixture bangumi = new Fixture(Source.BANGUMI);
    private final Fixture tmdb = new Fixture(Source.TMDB);
    private final EnumSet<Source> enabled = EnumSet.allOf(Source.class);
    private final MetadataRepository repository = new MetadataRepository(List.of(tmdb, douban, bangumi), new Bindings(), enabled::contains, Clock.systemUTC());

    @Test public void pinIsConfigScopedAndOnlySuppliesAvailableFields() {
        Identity pin = new Identity(Source.BANGUMI, MediaType.TV, "19");
        assertTrue(repository.pin(ONE, pin));
        assertEquals(pin, repository.pinned(ONE));
        assertNull(repository.pinned(TWO));
        DetailMetadata result = repository.resolve(ONE, QUERY, RAW, TMDB);
        assertEquals("BANGUMI title", result.title());
        assertEquals("BANGUMI summary", result.overview());
        assertEquals("TMDB cast", result.actors());
        assertEquals("TMDB title", repository.resolve(TWO, QUERY, RAW, TMDB).title());
        repository.clear(ONE);
        assertNull(repository.pinned(ONE));
        assertEquals("TMDB title", repository.resolve(ONE, QUERY, RAW, TMDB).title());
    }

    @Test public void fieldFallbackKeepsLegacyTmdbBeforeExternalThenRaw() {
        DetailMetadata result = repository.resolve(ONE, QUERY, RAW, TMDB);
        assertEquals("TMDB title", result.title());
        assertEquals("DOUBAN summary", result.overview());
        assertEquals("TMDB cast", result.actors());
        assertEquals("Raw summary", RAW.overview());
        assertEquals(0, tmdb.searches);
    }

    @Test public void noKeyDoesNotPreventOtherProvidersFromBeingSearched() throws Exception {
        tmdb.availability = Availability.NOT_CONFIGURED;
        assertEquals(Availability.NOT_CONFIGURED, repository.availability(ONE, Source.TMDB));
        assertTrue(repository.search(ONE, Source.TMDB, QUERY).isEmpty());
        assertEquals(0, tmdb.searches);
        assertEquals(1, repository.search(ONE, Source.DOUBAN, QUERY).size());
        assertEquals(1, repository.search(ONE, Source.BANGUMI, QUERY).size());
    }

    @Test public void ambiguousWrongYearWrongTypeAndDifferentSeasonNeverAutoAttach() {
        douban.candidates = List.of(douban.candidate("11", "Shared title", 2022, MediaType.TV),
                douban.candidate("12", "Shared title", 2022, MediaType.TV));
        bangumi.candidates = List.of(bangumi.candidate("21", "Shared title", 2016, MediaType.TV),
                bangumi.candidate("22", "Shared title", 2022, MediaType.MOVIE),
                bangumi.candidate("23", "Shared title Season 2", 2022, MediaType.TV));
        assertEquals(RAW, repository.resolve(ONE, QUERY, RAW, null));
        assertEquals(0, douban.details + bangumi.details);
    }

    @Test public void failedPinnedSourceFallsBackButRetainsTheChoice() {
        var pin = new Identity(Source.DOUBAN, MediaType.TV, "88");
        assertTrue(repository.pin(ONE, pin));
        douban.fail = true;
        assertEquals("BANGUMI title", repository.resolve(ONE, QUERY, RAW, null).title());
        assertEquals(pin, repository.pinned(ONE));
        assertEquals(0, douban.searches);
    }

    @Test public void disabledSourcesNeverReadNetworkOrEraseExistingEmbeddedData() {
        enabled.clear();
        assertEquals("TMDB title", repository.resolve(ONE, QUERY, RAW, TMDB).title());
        assertEquals(Availability.DISABLED, repository.availability(ONE, Source.DOUBAN));
        assertEquals(0, douban.searches + bangumi.searches + tmdb.searches);
        assertFalse(repository.pin(new Resource("", "movie", "1001"), new Identity(Source.DOUBAN, MediaType.TV, "88")));
    }

    @Test public void positiveCacheIsSharedAcrossConfigurationsButPartitionedByLanguage() throws Exception {
        repository.search(ONE, Source.BANGUMI, QUERY);
        repository.search(TWO, Source.BANGUMI, QUERY);
        assertEquals(1, bangumi.searches);
        repository.search(TWO, Source.BANGUMI, new Query(QUERY.title(), QUERY.year(), QUERY.type(), "en"));
        assertEquals(2, bangumi.searches);
    }

    @Test public void emptySearchDoesNotMaskProviderRecovery() throws Exception {
        List<Candidate> available = douban.candidates;
        douban.candidates = List.of();
        assertTrue(repository.search(ONE, Source.DOUBAN, QUERY).isEmpty());
        douban.candidates = available;
        assertEquals(available, repository.search(TWO, Source.DOUBAN, QUERY));
        assertEquals(2, douban.searches);
    }

    private static DetailMetadata metadata(String title, String overview, String actors) {
        return new DetailMetadata(title, overview, "", "", 0, "", "", actors, "", null);
    }

    private static final class Bindings implements MetadataRepository.Bindings {
        private final Map<Resource, Identity> values = new HashMap<>();
        @Override public Identity get(Resource resource) { return values.get(resource); }
        @Override public void put(Resource resource, Identity identity) { values.put(resource, identity); }
        @Override public void clear(Resource resource) { values.remove(resource); }
    }

    private static final class Fixture implements MetadataProvider {
        private final Source source;
        private List<Candidate> candidates;
        private Availability availability = Availability.AVAILABLE;
        private int searches;
        private int details;
        private boolean fail;

        Fixture(Source source) {
            this.source = source;
            candidates = List.of(candidate("1", QUERY.title(), QUERY.year(), QUERY.type()));
        }

        Candidate candidate(String id, String title, int year, MediaType type) {
            return new Candidate(new Identity(source, type, id), title, year, "");
        }
        @Override public Source source() { return source; }
        @Override public Availability availability(Resource resource) { return availability; }
        @Override public List<Candidate> search(Resource resource, Query query) {
            searches++;
            return candidates;
        }
        @Override public DetailMetadata detail(Resource resource, Identity identity, String language) throws IOException {
            details++;
            if (fail) throw new IOException();
            return metadata(source + " title", source + " summary", "");
        }
    }
}
