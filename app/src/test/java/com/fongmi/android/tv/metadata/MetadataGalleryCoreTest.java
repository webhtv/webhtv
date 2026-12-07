package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import org.junit.Test;
import java.time.Clock;
import java.util.*;
import static org.junit.Assert.*;

public class MetadataGalleryCoreTest {
    private static final Resource RESOURCE = new Resource("cfg", "site", "9");
    private static final Query QUERY = new Query("Gallery Film", 2023, MediaType.MOVIE, "zh-CN");
    private static final DetailMetadata RAW = new DetailMetadata("Raw", "", "", "", 2023, "", "", "", "", null);

    @Test public void photosRuleDefaultsToTmdbAndDoubanAggregateAndRejectsBangumiOrSource() {
        var rules = MetadataFieldRules.defaults();
        assertEquals(Mode.AGGREGATE, rules.rule(Field.PHOTOS).mode());
        assertEquals(List.of(Origin.TMDB, Origin.DOUBAN), rules.rule(Field.PHOTOS).order());
        assertTrue(MetadataFieldRules.supports(Field.PHOTOS, Origin.TMDB));
        assertTrue(MetadataFieldRules.supports(Field.PHOTOS, Origin.DOUBAN));
        assertFalse(MetadataFieldRules.supports(Field.PHOTOS, Origin.BANGUMI));
        assertFalse(MetadataFieldRules.supports(Field.PHOTOS, Origin.SOURCE));
        var filtered = rules.withRule(Field.PHOTOS, new Rule(Mode.PRIORITY, List.of(Origin.BANGUMI, Origin.DOUBAN, Origin.SOURCE)));
        assertEquals(Mode.PRIORITY, filtered.rule(Field.PHOTOS).mode());
        assertEquals(List.of(Origin.DOUBAN), filtered.rule(Field.PHOTOS).order());
    }

    @Test public void detailMetadataNormalizesDeduplicatesAndCapsPhotos() {
        List<String> input = new ArrayList<>();
        input.add("https://img.example/1.jpg");
        input.add("ftp://bad.example/2.jpg");
        input.add("https://img.example/1.jpg");
        for (int i = 2; i <= 30; i++) input.add("https://img.example/" + i + ".jpg");
        var data = new DetailMetadata("T", "", "", "", 2023, "", "", "", "", null, List.of(), input);
        assertEquals(24, data.photos().size());
        assertEquals("https://img.example/1.jpg", data.photos().get(0));
        assertFalse(data.photos().contains("ftp://bad.example/2.jpg"));
        assertThrows(UnsupportedOperationException.class, () -> data.photos().clear());
        assertTrue(RAW.photos().isEmpty());
    }

    @Test public void resolvePhotosAggregatesTmdbAndDoubanWithoutBlockingTextOrRepeatingSearch() {
        var douban = new PhotoFixture(Source.DOUBAN, List.of("https://douban.example/a.jpg", "https://tmdb.example/1.jpg"));
        var bangumi = new PhotoFixture(Source.BANGUMI, List.of("https://bgm.example/cover.jpg"));
        var repo = new MetadataRepository(List.of(douban, bangumi), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return null; }
            public void put(Resource r, Identity i) {}
            public void clear(Resource r) {}
        }, s -> true, Clock.systemUTC(), MetadataFieldRules::defaults);
        var tmdb = new DetailMetadata("Tmdb", "", "", "", 2023, "", "", "", "", null, List.of(),
                List.of("https://tmdb.example/1.jpg", "https://tmdb.example/2.jpg"));
        List<String> photos = repo.resolvePhotos(RESOURCE, QUERY, tmdb);
        assertEquals(List.of("https://tmdb.example/1.jpg", "https://tmdb.example/2.jpg", "https://douban.example/a.jpg"), photos);
        assertEquals(1, douban.photoCalls);
        assertEquals(0, bangumi.photoCalls);
    }

    @Test public void resolvePhotosRespectsEmptyRuleAndPriorityMode() {
        var douban = new PhotoFixture(Source.DOUBAN, List.of("https://douban.example/a.jpg"));
        MetadataFieldRules[] rules = {MetadataFieldRules.defaults().withRule(Field.PHOTOS, new Rule(Mode.AGGREGATE, List.of()))};
        var repo = new MetadataRepository(List.of(douban), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return null; }
            public void put(Resource r, Identity i) {}
            public void clear(Resource r) {}
        }, s -> true, Clock.systemUTC(), () -> rules[0]);
        var tmdb = new DetailMetadata("Tmdb", "", "", "", 2023, "", "", "", "", null, List.of(), List.of("https://tmdb.example/1.jpg"));
        assertTrue(repo.resolvePhotos(RESOURCE, QUERY, tmdb).isEmpty());
        assertEquals(0, douban.photoCalls);
        rules[0] = MetadataFieldRules.defaults().withRule(Field.PHOTOS, new Rule(Mode.PRIORITY, List.of(Origin.TMDB, Origin.DOUBAN)));
        assertEquals(List.of("https://tmdb.example/1.jpg"), repo.resolvePhotos(RESOURCE, QUERY, tmdb));
        assertEquals(0, douban.photoCalls);
    }

    @Test public void fillPreservesPhotoListAndAllRatingsWhenOnlyTextFallsBack() {
        var first = new DetailMetadata("", "", "", "", 0, "", "", "", "", null,
                List.of(new Rating(Source.TMDB, 7, 10), new Rating(Source.DOUBAN, 8, 10)),
                List.of("https://images.example/current.jpg"));
        var fallback = new DetailMetadata("Fallback", "", "", "", 2023, "", "", "", "", null,
                List.of(), List.of("https://images.example/fallback.jpg"));
        var filled = first.fill(fallback);
        assertEquals("Fallback", filled.title());
        assertEquals(first.ratings(), filled.ratings());
        assertEquals(first.photos(), filled.photos());
        assertEquals(fallback.photos(), RAW.fill(fallback).photos());
    }

    @Test public void photoUrlsMustBeAbsoluteHttpImagesWithoutMalformedHosts() {
        assertEquals(List.of("https://img.example/ok.jpg"), DetailMetadata.normalizePhotos(List.of(
                "https://", "https://bad host/a.jpg", "https:///missing-host.jpg", "http://user:password@img.example/a.jpg",
                "javascript:alert(1)", "https://img.example/ok.jpg")));
    }

    @Test public void pinnedTmdbFailureNeverFallsBackToUnidentifiedPreviousGallery() {
        Identity selected = new Identity(Source.TMDB, MediaType.MOVIE, "9");
        var tmdb = new PhotoFixture(Source.TMDB, List.of());
        var repo = new MetadataRepository(List.of(tmdb), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return selected; }
            public void put(Resource r, Identity i) {}
            public void clear(Resource r) {}
        }, source -> true, Clock.systemUTC(), () -> MetadataFieldRules.defaults().withRule(Field.PHOTOS,
                new Rule(Mode.PRIORITY, List.of(Origin.TMDB))));
        var previous = new DetailMetadata("Movie 7", "", "", "", 2023, "", "", "", "", null, List.of(),
                List.of("https://img.example/movie7.jpg"));
        assertTrue(repo.resolvePhotos(RESOURCE, QUERY, previous).isEmpty());
    }

    @Test public void disabledSourceDoesNotExposeSuppliedTmdbPhotos() {
        var repo = new MetadataRepository(List.of(), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return null; }
            public void put(Resource r, Identity i) {}
            public void clear(Resource r) {}
        }, source -> false, Clock.systemUTC());
        var previous = new DetailMetadata("Tmdb", "", "", "", 2023, "", "", "", "", null, List.of(),
                List.of("https://img.example/movie.jpg"));
        assertTrue(repo.resolvePhotos(RESOURCE, QUERY, previous).isEmpty());
    }

    @Test public void sourceTurnedOffDuringLoadCannotReturnOrCachePhotos() {
        boolean[] available = {true};
        int[] calls = {0};
        MetadataProvider provider = new MetadataProvider() {
            public Source source() { return Source.DOUBAN; }
            public List<Candidate> search(Resource r, Query q) { return List.of(); }
            public DetailMetadata detail(Resource r, Identity i, String l) { return null; }
            public List<String> photos(Resource r, Identity i, String l) {
                calls[0]++;
                available[0] = false;
                return List.of("https://img.example/10.jpg");
            }
        };
        var repo = new MetadataRepository(List.of(provider), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return new Identity(Source.DOUBAN, MediaType.MOVIE, "10"); }
            public void put(Resource r, Identity i) {}
            public void clear(Resource r) {}
        }, source -> available[0], Clock.systemUTC());
        assertTrue(repo.resolvePhotos(RESOURCE, QUERY, null).isEmpty());
        available[0] = true;
        assertTrue(repo.resolvePhotos(RESOURCE, QUERY, null).isEmpty());
        assertEquals(2, calls[0]);
    }

    @Test public void manualPhotoAggregationUsesVerifiedSelectedTitleInsteadOfOriginalQuery() {
        Query[] searched = {null};
        int[] tmdbDetails = {0};
        Identity pin = new Identity(Source.TMDB, MediaType.MOVIE, "9");
        MetadataProvider tmdb = new MetadataProvider() {
            public Source source() { return Source.TMDB; }
            public List<Candidate> search(Resource r, Query q) { return List.of(); }
            public DetailMetadata detail(Resource r, Identity i, String l) {
                tmdbDetails[0]++;
                return new DetailMetadata("Selected B", "", "", "", 2024, "", "", "", "", null);
            }
            public List<String> photos(Resource r, Identity i, String l) { return List.of("https://img.example/B-tmdb.jpg"); }
        };
        MetadataProvider douban = new MetadataProvider() {
            public Source source() { return Source.DOUBAN; }
            public List<Candidate> search(Resource r, Query q) {
                searched[0] = q;
                return List.of(new Candidate(new Identity(Source.DOUBAN, MediaType.MOVIE, q.title().equals("Selected B") ? "29" : "27"), q.title(), q.year(), ""));
            }
            public DetailMetadata detail(Resource r, Identity i, String l) { return RAW; }
            public List<String> photos(Resource r, Identity i, String l) {
                return List.of("https://img.example/" + (i.id().equals("29") ? "B-douban" : "A-douban") + ".jpg");
            }
        };
        var repo = new MetadataRepository(List.of(tmdb, douban), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return pin; }
            public void put(Resource r, Identity i) {}
            public void clear(Resource r) {}
        }, source -> true, Clock.systemUTC());
        var old = new DetailMetadata("Original A", "Old A synopsis", "", "", 2023, "", "", "", "", null, List.of(),
                List.of("https://img.example/A-tmdb.jpg"));
        var resolved = repo.resolve(RESOURCE, QUERY, RAW, old);
        assertNotEquals("Old A synopsis", resolved.overview());
        int beforePhotos = tmdbDetails[0];
        assertEquals(List.of("https://img.example/B-tmdb.jpg", "https://img.example/B-douban.jpg"), repo.resolvePhotos(RESOURCE, QUERY, old));
        assertEquals("Selected B", searched[0].title());
        assertEquals(2024, searched[0].year());
        assertEquals("Photo stage must not repeat TMDB detail", beforePhotos, tmdbDetails[0]);
    }

    @Test public void unknownPinnedSubjectNeverAggregatesIdentitylessEmbeddedImages() {
        var douban = new PhotoFixture(Source.DOUBAN, List.of("https://img.example/B-douban.jpg"));
        var repo = new MetadataRepository(List.of(douban), new MetadataRepository.Bindings() {
            public Identity get(Resource r) { return new Identity(Source.DOUBAN, MediaType.MOVIE, "29"); }
            public void put(Resource r, Identity i) {}
            public void clear(Resource r) {}
        }, source -> true, Clock.systemUTC());
        var old = new DetailMetadata("Old A", "", "", "", 2023, "", "", "", "", null, List.of(),
                List.of("https://img.example/A-tmdb.jpg"));
        assertEquals(List.of("https://img.example/B-douban.jpg"), repo.resolvePhotos(RESOURCE, QUERY, old));
    }

    private static final class PhotoFixture implements MetadataProvider {
        private final Source source;
        private final List<String> photos;
        int photoCalls;
        PhotoFixture(Source source, List<String> photos) { this.source = source; this.photos = photos; }
        public Source source() { return source; }
        public List<Candidate> search(Resource r, Query q) {
            return List.of(new Candidate(new Identity(source, MediaType.MOVIE, "10"), q.title(), q.year(), ""));
        }
        public DetailMetadata detail(Resource r, Identity id, String lang) {
            return new DetailMetadata(source.name(), "", "", "", 2023, "", "", "", "", null);
        }
        public List<String> photos(Resource r, Identity id, String lang) {
            photoCalls++;
            return photos;
        }
    }
}
