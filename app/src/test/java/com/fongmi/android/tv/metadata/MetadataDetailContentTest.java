package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.bean.TmdbPerson;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.robolectric.annotation.Config(sdk = 28, application = android.app.Application.class)
public class MetadataDetailContentTest {
    private MetadataPeople.Credit credit(Source source, String id, String name, String role) {
        return new MetadataPeople.Credit(new MetadataPeople.Ref(source, id, MetadataPeople.EntityKind.PERSON), name, role, "https://example.com/face.jpg", MetadataPeople.CreditKind.CAST);
    }
    @Test public void photosKeepNativeAndAppendDistinctUrls() {
        var content = new MetadataDetailContent(List.of("https://a/1", "https://a/2", "https://a/2"), List.of(), List.of(), false);
        assertEquals(List.of("https://a/1", "https://a/2"), content.mergePhotos(List.of("https://a/1")));
    }
    @Test public void identicalNamesDoNotMergeDifferentSourceIdentities() {
        var nativePerson = new TmdbPerson(42, "Same", "Actor", "", "Acting", "");
        var content = new MetadataDetailContent(List.of(), List.of(credit(Source.TMDB, "42", "Same", "Actor"), credit(Source.DOUBAN, "42", "Same", "Actor"), credit(Source.BANGUMI, "42", "Same", "Actor")), List.of(), false);
        var cast = content.mergeCast(List.of(nativePerson));
        assertEquals(3, cast.size());
        assertSame(nativePerson, cast.get(0));
        assertEquals(Source.DOUBAN, cast.get(1).getMetadataRef().source());
        assertEquals(Source.BANGUMI, cast.get(2).getMetadataRef().source());
    }
    @Test public void sameSourceNewIdentityRefreshesNativeAdapterEvenWhenPresentationIsIdentical() throws Exception {
        var adapter = new com.fongmi.android.tv.ui.adapter.TmdbCastAdapter();
        var first = new TmdbPerson(credit(Source.DOUBAN, "11", "Same", "Actor"));
        var second = new TmdbPerson(credit(Source.DOUBAN, "22", "Same", "Actor"));
        var same = adapter.getClass().getDeclaredMethod("sameItem", TmdbPerson.class, TmdbPerson.class);
        same.setAccessible(true);
        assertFalse((boolean) same.invoke(adapter, first, second));
        assertEquals(0, first.getPersonId());
        assertEquals(0, second.getPersonId());
    }

    @Test public void loaderCollectsMultipleSourcesWithoutRetainingInvalidScopes() {
        var providers = new java.util.ArrayList<MetadataProvider>();
        for (var source : List.of(Source.DOUBAN, Source.BANGUMI)) providers.add(new MetadataProvider() {
            public Source source() { return source; }
            public List<DetailMetadata.Candidate> search(DetailMetadata.Resource resource, DetailMetadata.Query query) {
                return List.of(new DetailMetadata.Candidate(new DetailMetadata.Identity(source, query.type(), "42"), query.title(), query.year(), ""));
            }
            public DetailMetadata detail(DetailMetadata.Resource resource, DetailMetadata.Identity identity, String language) { return null; }
            public List<MetadataPeople.Credit> people(DetailMetadata.Resource resource, DetailMetadata.Identity identity, String language) {
                return List.of(credit(source, "51", "Same", "Actor"));
            }
        });
        var repository = new MetadataRepository(providers, new MetadataRepository.Bindings() {
            public DetailMetadata.Identity get(DetailMetadata.Resource resource) { return null; }
            public void put(DetailMetadata.Resource resource, DetailMetadata.Identity identity) {}
            public void clear(DetailMetadata.Resource resource) {}
        }, source -> true, java.time.Clock.systemUTC());
        var resource = new DetailMetadata.Resource("fixture", "site", "1");
        var query = new DetailMetadata.Query("Fixture", 2024, DetailMetadata.MediaType.MOVIE, "en");
        var content = MetadataDetailContent.load(repository, resource, query, null);
        assertEquals(2, content.credits().size());
        assertNotEquals(content.credits().get(0).ref(), content.credits().get(1).ref());
        assertEquals(2, content.mergeCast(List.of()).size());
    }

    @Test public void classificationNeverUsesCharacterOrJobText() {
        var actor = credit(Source.TMDB, "11", "Actor", "The Director");
        var crew = new MetadataPeople.Credit(new MetadataPeople.Ref(Source.TMDB, "12", MetadataPeople.EntityKind.PERSON), "Crew", "Stunts", "", MetadataPeople.CreditKind.CREW);
        var unknown = new MetadataPeople.Credit(new MetadataPeople.Ref(Source.DOUBAN, "13", MetadataPeople.EntityKind.PERSON), "Unknown", "Actor", "");
        var content = new MetadataDetailContent(List.of(), List.of(actor, crew, unknown), List.of(), false);
        assertEquals(List.of("11"), content.mergeCast(List.of()).stream().map(p -> p.getMetadataRef().id()).toList());
        assertEquals(List.of("12"), content.mergeCrew(List.of()).stream().map(p -> p.getMetadataRef().id()).toList());
    }

    @Test public void emptyContentPreservesNativeRows() {
        var nativePerson = new TmdbPerson(3, "Native", "Actor", "", "Acting", "");
        assertEquals(List.of(nativePerson), MetadataDetailContent.EMPTY.mergeCast(List.of(nativePerson)));
        assertEquals(List.of("native"), MetadataDetailContent.EMPTY.mergePhotos(List.of("native")));
    }
    @Test public void crewIsNotMisrepresentedAsCastAndDuplicatesAreStable() {
        var director = new MetadataPeople.Credit(new MetadataPeople.Ref(Source.DOUBAN, "33", MetadataPeople.EntityKind.PERSON), "Director", "Sound", "", MetadataPeople.CreditKind.CREW);
        var actor = credit(Source.DOUBAN, "44", "Actor", "饰 本人");
        var content = new MetadataDetailContent(List.of(), List.of(director, director, actor), List.of(), false);
        assertEquals(1, content.mergeCrew(List.of()).size());
        assertEquals(1, content.mergeCast(List.of()).size());
        assertEquals("33", content.mergeCrew(List.of()).get(0).getMetadataRef().id());
    }
}
