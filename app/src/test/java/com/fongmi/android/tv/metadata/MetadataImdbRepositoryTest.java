package com.fongmi.android.tv.metadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import org.junit.Test;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class MetadataImdbRepositoryTest {
    private final Resource resource = new Resource("cfg", "site", "1");
    private final Query query = new Query("Movie", 2023, MediaType.MOVIE, "en");
    private final Identity tmdb = new Identity(Source.TMDB, MediaType.MOVIE, "1");
    private final Identity douban = new Identity(Source.DOUBAN, MediaType.MOVIE, "2");
    private MetadataFieldRules rules = MetadataFieldRules.defaults();
    private final Set<Source> disabled = EnumSet.noneOf(Source.class);
    private final Map<Resource, Identity> pins = new HashMap<>();
    private final AtomicInteger imdbCalls = new AtomicInteger();
    private final List<Identity> resolved = new ArrayList<>();
    private MetadataProvider provider(Source source) {
        return new MetadataProvider() {
            public Source source() { return source; }
            public List<Candidate> search(Resource r, Query q) { return List.of(new Candidate(source == Source.TMDB ? tmdb : douban, q.title(), q.year(), "")); }
            public DetailMetadata detail(Resource r, Identity id, String language) { return metadata(new Rating(source, 7, 10)); }
        };
    }
    private MetadataRepository repository() {
        return new MetadataRepository(List.of(provider(Source.TMDB), provider(Source.DOUBAN)), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return pins.get(r); }
            public void put(Resource r, Identity i) { pins.put(r, i); }
            public void clear(Resource r) { pins.remove(r); }
        }, source -> !disabled.contains(source), Clock.systemUTC(), () -> rules).withImdbRatings((id, language, hint) -> {
            imdbCalls.incrementAndGet(); resolved.add(id); return new Rating(RatingSource.IMDB, 8.5, 10);
        });
    }
    private DetailMetadata metadata(Rating... ratings) { return new DetailMetadata("Movie", "", "", "", 2023, "", "", "", "", null, List.of(ratings)); }
    @Test public void aggregateIncludesDistinctImdbWithoutTreatingItAsIdentitySource() {
        DetailMetadata result = repository().resolve(resource, query, DetailMetadata.EMPTY, metadata(new Rating(Source.TMDB, 7, 10)), tmdb, "tt1234567");
        assertEquals(1, result.ratings().stream().filter(r -> r.source() == RatingSource.IMDB).count());
        assertTrue(result.ratings().stream().anyMatch(r -> r.source() == RatingSource.TMDB));
        assertEquals(1, imdbCalls.get()); assertEquals(tmdb, resolved.get(0));
    }
    @Test public void disabledProvidersNeverSupplyImdbAndRulesCanOmitIt() {
        MetadataRepository repo = repository(); disabled.addAll(List.of(Source.TMDB, Source.DOUBAN));
        assertTrue(repo.resolve(resource, query, DetailMetadata.EMPTY, null, tmdb, "tt1234567").ratings().isEmpty());
        assertEquals(0, imdbCalls.get());
        disabled.clear(); rules = rules.withRule(Field.RATING, new Rule(Mode.AGGREGATE, List.of(Origin.TMDB)));
        repo.resolve(resource, query, DetailMetadata.EMPTY, metadata(new Rating(Source.TMDB, 7, 10)), tmdb, "tt1234567");
        assertEquals(0, imdbCalls.get());
    }
    @Test public void explicitPinWinsAndPriorityStopsBeforeLaterImdb() {
        MetadataRepository repo = repository(); pins.put(resource, douban);
        rules = rules.withRule(Field.RATING, new Rule(Mode.AGGREGATE, List.of(Origin.IMDB)));
        repo.resolve(resource, query, DetailMetadata.EMPTY, null, tmdb, "tt1234567");
        assertEquals(douban, resolved.get(0));
        pins.clear(); imdbCalls.set(0);
        rules = rules.withRule(Field.RATING, new Rule(Mode.PRIORITY, List.of(Origin.TMDB, Origin.IMDB)));
        assertEquals(RatingSource.TMDB, repo.resolve(resource, query, DetailMetadata.EMPTY, metadata(new Rating(Source.TMDB, 7, 10)), tmdb, "tt1234567").ratings().get(0).source());
        assertEquals(0, imdbCalls.get());
    }
}
