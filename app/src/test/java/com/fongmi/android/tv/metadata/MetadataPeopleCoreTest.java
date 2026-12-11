package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
import org.junit.Test;
import java.io.IOException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class MetadataPeopleCoreTest {
    private static final Resource RESOURCE = new Resource("cfg", "site", "9");
    private static final Query QUERY = new Query("People movie", 2023, MediaType.MOVIE, "zh-CN");
    private final Fixture tmdb = new Fixture(Source.TMDB);
    private final Fixture douban = new Fixture(Source.DOUBAN);
    private final Fixture bangumi = new Fixture(Source.BANGUMI);
    private final Map<Resource, Identity> pins = new HashMap<>();
    private final AtomicLong revision = new AtomicLong();
    private final Set<Source> disabled = EnumSet.noneOf(Source.class);
    private MetadataFieldRules rules = MetadataFieldRules.defaults();
    private final MetadataRepository repository = new MetadataRepository(List.of(tmdb, douban, bangumi), new MetadataRepository.Bindings() {
        public Identity get(Resource resource) { return pins.get(resource); }
        public void put(Resource resource, Identity identity) { pins.put(resource, identity); }
        public void clear(Resource resource) { pins.remove(resource); }
    }, source -> !disabled.contains(source), Clock.systemUTC(), () -> rules, revision::get);

    @Test public void textStripsActiveHtmlAndPreservesReadableLines() {
        for (String tag : List.of("script", "style", "iframe", "object")) {
            assertEquals("One & two\nThree\nFour", MetadataPeople.plainText("<p>One &amp; two</p><" + tag
                    + ">bad\ncode</" + tag + "><p>Three<br/>Four</p>"));
        }
        assertEquals("one\ntwo", MetadataPeople.plainText("one\r\ntwo"));
        assertEquals("", MetadataPeople.plainText(null));
        assertEquals("safe", MetadataPeople.plainText("safe<script>never closed"));
    }

    @Test public void modelQualifiesIdentityValidatesIdsAndKeepsNativeTypes() {
        Ref person = new Ref(Source.BANGUMI, "7", EntityKind.PERSON);
        assertNotEquals(person, new Ref(Source.BANGUMI, "7", EntityKind.COMPANY));
        assertNotEquals(person, new Ref(Source.DOUBAN, "7", EntityKind.PERSON));
        assertEquals("https://bgm.tv/person/7", person.safeExternalUri().toString());
        assertEquals("https://movie.douban.com/celebrity/7", new Ref(Source.DOUBAN,"7",EntityKind.PERSON).safeExternalUri().toString());
        assertEquals("https://www.themoviedb.org/person/7", new Ref(Source.TMDB,"7",EntityKind.PERSON).safeExternalUri().toString());
        for (String id : List.of("0", "01", "-1", "1/2", "1234567890123456789", "https://evil"))
            assertThrows(IllegalArgumentException.class, () -> new Ref(Source.TMDB, id, EntityKind.PERSON));
        var attributes = new ArrayList<>(List.of(new Attribute("<b>Born</b>", "2000")));
        var profile = new Person(person, "<b>Name</b>", null, attributes, "javascript:bad");
        attributes.clear();
        assertEquals("Name", profile.name());
        assertEquals("", profile.biography());
        assertEquals("", profile.portrait());
        assertEquals(1, profile.attributes().size());
        assertThrows(UnsupportedOperationException.class, () -> profile.attributes().clear());
        assertEquals("2", new Work(Source.BANGUMI, "3", "2", "Animation", null, 2020, null, null).nativeType());
        assertEquals(List.of("https://image/a"), new Photos(List.of("https://image/a", "https://image/a", "file:///bad"), true).items());
        assertTrue(new Works(null, true).items().isEmpty());
    }

    @Test public void providerDefaultsRejectUnsupportedLoads() throws Exception {
        MetadataProvider provider = new MetadataProvider() {
            public Source source() { return Source.DOUBAN; }
            public List<Candidate> search(Resource r, Query q) { return douban.candidates; }
            public DetailMetadata detail(Resource r, Identity i, String language) { return null; }
        };
        assertEquals(douban.candidates, provider.searchPeople(RESOURCE, QUERY));
        assertThrows(UnsupportedOperationException.class, () -> provider.people(RESOURCE, douban.subject, ""));
        assertThrows(UnsupportedOperationException.class, () -> provider.person(RESOURCE, douban.ref, ""));
        assertThrows(UnsupportedOperationException.class, () -> provider.personPhotos(RESOURCE, douban.ref, ""));
        assertThrows(UnsupportedOperationException.class, () -> provider.personWorks(RESOURCE, douban.ref, ""));
    }

    @Test public void sourcesFollowOrderPinAndAvailabilityWithoutIo() {
        assertEquals(List.of(Source.TMDB, Source.DOUBAN, Source.BANGUMI), repository.peopleSources(RESOURCE));
        rules = rules.withRule(Field.PEOPLE, new Rule(Mode.PRIORITY, List.of(Origin.BANGUMI, Origin.DOUBAN)));
        assertEquals(List.of(Source.BANGUMI, Source.DOUBAN), repository.peopleSources(RESOURCE));
        repository.pin(RESOURCE, tmdb.subject);
        assertEquals(List.of(Source.TMDB, Source.BANGUMI, Source.DOUBAN), repository.peopleSources(RESOURCE));
        disabled.add(Source.TMDB);
        bangumi.available = Availability.NOT_CONFIGURED;
        assertEquals(List.of(Source.DOUBAN), repository.peopleSources(RESOURCE));
        rules = rules.withRule(Field.PEOPLE, new Rule(Mode.PRIORITY, List.of()));
        assertFalse(repository.peopleAvailable(RESOURCE));
        assertTrue(repository.peopleSources(null).isEmpty());
        assertEquals(0, tmdb.calls + douban.calls + bangumi.calls);
    }

    @Test public void onlyUniqueExactNormalizedTitleYearAndTypeMatch() throws Exception {
        douban.candidates = List.of(new Candidate(douban.subject, "Ｐｅｏｐｌｅ　ＭＯＶＩＥ", 2023, ""));
        assertEquals(douban.subject, scope().subject());
        assertEquals(1, douban.searchCalls);
        douban.candidates = List.of(new Candidate(douban.subject, QUERY.title(), 2022, ""));
        assertNull(scope());
        douban.candidates = List.of(new Candidate(new Identity(Source.DOUBAN, MediaType.TV, "31"), QUERY.title(), 2023, ""));
        assertNull(scope());
        douban.candidates = List.of(new Candidate(douban.subject, "Other movie", 2023, ""));
        assertNull(scope());
        douban.candidates = List.of(candidate(douban.subject), candidate(new Identity(Source.DOUBAN, MediaType.MOVIE,"32")));
        assertNull(scope());
        douban.candidates = List.of(candidate(douban.subject), candidate(douban.subject));
        assertNotNull(scope());
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, new Query(QUERY.title(), 0, MediaType.MOVIE,"")));
    }

    @Test public void unknownQueryUsesUniqueTypedFreshMatchWhenTmdbIsNotConfigured() throws Exception {
        tmdb.available = Availability.NOT_CONFIGURED;
        Query query = new Query(QUERY.title(), 2023, MediaType.UNKNOWN, "zh-CN");
        douban.candidates = List.of(new Candidate(douban.subject, "Ｐｅｏｐｌｅ　ＭＯＶＩＥ", 2023, ""));
        Scope accepted = repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query);
        assertNotNull(accepted);
        assertEquals(douban.subject, accepted.subject());
        assertEquals(List.of(douban.credit), repository.people(accepted, query.language()));
        assertEquals(query, douban.lastQuery);
        assertEquals(1, douban.searchCalls);
        assertEquals(0, tmdb.calls);
    }

    @Test public void unknownQueryWithoutTmdbAcceptsOneDistinctMovieOrTvIdentity() throws Exception {
        MetadataRepository keyless = new MetadataRepository(List.of(douban), new MetadataRepository.Bindings() {
            public Identity get(Resource resource) { return pins.get(resource); }
            public void put(Resource resource, Identity identity) { pins.put(resource, identity); }
            public void clear(Resource resource) { pins.remove(resource); }
        }, source -> true, Clock.systemUTC());
        Query query = new Query(QUERY.title(), 2023, MediaType.UNKNOWN, "");
        assertEquals(List.of(Source.DOUBAN), keyless.peopleSources(RESOURCE));
        for (MediaType type : List.of(MediaType.MOVIE, MediaType.TV)) {
            Identity identity = new Identity(Source.DOUBAN, type, "31");
            douban.candidates = List.of(candidate(identity), candidate(identity));
            Scope accepted = keyless.resolvePeopleScope(RESOURCE, Source.DOUBAN, query);
            assertNotNull(accepted);
            assertEquals(identity, accepted.subject());
            assertEquals(List.of(douban.credit), keyless.people(accepted, ""));
        }
        assertEquals(2, douban.searchCalls);
    }

    @Test public void unknownQueryRejectsMovieTvAndMultipleIdAmbiguity() throws Exception {
        Query query = new Query(QUERY.title(), 2023, MediaType.UNKNOWN, "");
        for (Identity other : List.of(new Identity(Source.DOUBAN, MediaType.TV, "31"),
                new Identity(Source.DOUBAN, MediaType.MOVIE, "32"))) {
            douban.candidates = List.of(candidate(douban.subject), candidate(other), candidate(douban.subject));
            assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        }
        assertEquals(2, douban.searchCalls);
    }

    @Test public void unknownQueryStillRequiresTitleYearAndResolvedCandidateType() throws Exception {
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, new Query(QUERY.title(), 0, MediaType.UNKNOWN, "")));
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, new Query(" ", 2023, MediaType.UNKNOWN, "")));
        assertEquals(0, douban.searchCalls);
        Query query = new Query(QUERY.title(), 2023, MediaType.UNKNOWN, "");
        for (Candidate invalid : List.of(
                new Candidate(douban.subject, QUERY.title(), 0, ""),
                new Candidate(douban.subject, QUERY.title(), 2022, ""),
                new Candidate(douban.subject, "Another title", 2023, ""),
                candidate(new Identity(Source.DOUBAN, MediaType.UNKNOWN, "31")))) {
            douban.candidates = List.of(invalid);
            assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        }
        assertEquals(4, douban.searchCalls);
    }

    @Test public void unknownQueryCannotUseScalarCacheAfterFreshEmptyOrError() throws Exception {
        Query query = new Query(QUERY.title(), 2023, MediaType.UNKNOWN, "");
        assertEquals(List.of(candidate(douban.subject)), repository.search(RESOURCE, Source.DOUBAN, query));
        douban.candidates = List.of();
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        douban.error = new IOException("fresh people search failed");
        assertSame(douban.error, assertThrows(IOException.class,
                () -> repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query)));
        assertEquals(2, douban.searchCalls);
        assertEquals(List.of(candidate(douban.subject)), repository.search(RESOURCE, Source.DOUBAN, query));
        assertEquals(0, tmdb.searchCalls + bangumi.searchCalls);
    }

    @Test public void unknownQueryKeepsSourcePolicyAndInFlightInvalidationGates() throws Exception {
        Query query = new Query(QUERY.title(), 2023, MediaType.UNKNOWN, "");
        disabled.add(Source.DOUBAN);
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        disabled.clear();
        rules = rules.withRule(Field.PEOPLE, new Rule(Mode.PRIORITY, List.of()));
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        assertEquals(0, douban.searchCalls);
        rules = MetadataFieldRules.defaults();
        douban.after = () -> revision.addAndGet(2);
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        douban.after = repository::clearCache;
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        douban.after = () -> {};
        Scope accepted = repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query);
        assertNotNull(accepted);
        assertTrue(repository.peopleCurrent(accepted));
        assertEquals(3, douban.searchCalls);
    }

    @Test public void unavailableTmdbPinDoesNotAuthorizeRawQueryFallback() throws Exception {
        assertTrue(repository.pin(RESOURCE, tmdb.subject));
        tmdb.available = Availability.NOT_CONFIGURED;
        Query query = new Query(QUERY.title(), 2023, MediaType.UNKNOWN, "");
        repository.resolve(RESOURCE, query, DetailMetadata.EMPTY, null);
        assertNull(repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, query));
        assertEquals(0, douban.searchCalls);
        assertEquals(tmdb.subject, repository.pinned(RESOURCE));
    }

    @Test public void doubanPinCannotSupplyBackdropWhenFieldExcludesDouban() {
        assertTrue(repository.pin(RESOURCE, douban.subject));
        douban.metadata = new DetailMetadata("Pinned title", "", "", "https://img.test/douban-landscape.jpg", 2023, "", "", "", "", null);
        DetailMetadata raw = new DetailMetadata("Raw title", "", "", "https://img.test/source.jpg", 2023, "", "", "", "", null);
        rules = rules.withRule(Field.TITLE, new Rule(Mode.PRIORITY, List.of(Origin.SOURCE)))
                .withRule(Field.POSTER, new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN, Origin.SOURCE)));
        for (List<Origin> order : List.of(List.<Origin>of(), List.of(Origin.SOURCE), List.of(Origin.TMDB, Origin.SOURCE))) {
            rules = rules.withRule(Field.BACKDROP, new Rule(Mode.PRIORITY, order));
            DetailMetadata resolved = repository.resolve(RESOURCE, QUERY, raw, null);
            assertEquals(raw.backdrop(), resolved.backdrop());
            assertEquals("Pinned title", resolved.title());
        }
        rules = rules.withRule(Field.BACKDROP, new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN, Origin.SOURCE)));
        assertEquals(douban.metadata.backdrop(), repository.resolve(RESOURCE, QUERY, raw, null).backdrop());
        assertEquals(douban.subject, repository.pinned(RESOURCE));
    }

    @Test public void sameSourcePinSkipsSearchAndCrossPinRequiresCurrentSnapshot() throws Exception {
        repository.pin(RESOURCE, douban.subject);
        assertEquals(douban.subject, scope().subject());
        assertEquals(0, douban.searchCalls);
        repository.pin(RESOURCE, tmdb.subject);
        assertNull(scope());
        assertEquals(0, douban.searchCalls);
        tmdb.metadata = new DetailMetadata("Selected", "", "", "", 2021, "", "", "", "", null);
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        douban.candidates = List.of(new Candidate(douban.subject, "Selected", 2021, ""));
        Scope accepted = scope();
        assertNotNull(accepted);
        assertEquals(new Query("Selected", 2021, MediaType.MOVIE, "zh-CN"), douban.lastQuery);
        tmdb.metadata = null;
        repository.clearCache();
        assertNull(scope());
        assertFalse(repository.peopleCurrent(accepted));
    }

    @Test public void scopesAreOpaqueAndConfigSpecificAndOldCloseCannotKillNew() throws Exception {
        Scope old = scope();
        assertNotNull(old);
        assertFalse(repository.peopleCurrent(new Scope(old.resource(), old.subject(), old.token())));
        assertNull(repository.people(new Scope(old.resource(), old.subject(), old.token()), ""));
        Resource other = new Resource("other-config", "site", "9");
        Scope separate = repository.resolvePeopleScope(other, Source.DOUBAN, QUERY);
        assertTrue(repository.peopleCurrent(old));
        assertTrue(repository.peopleCurrent(separate));
        Scope current = scope();
        assertFalse(repository.peopleCurrent(old));
        repository.invalidatePeople(old);
        assertTrue(repository.peopleCurrent(current));
        repository.invalidatePeople(current);
        assertFalse(repository.peopleCurrent(current));
        assertTrue(repository.peopleCurrent(separate));
    }

    @Test public void detailsRequireAcceptedCreditsSourceAndExactKind() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        assertNull(repository.person(scope, douban.ref, ""));
        assertNull(repository.personPhotos(scope, douban.ref, ""));
        assertNull(repository.personWorks(scope, douban.ref, ""));
        assertEquals(0, douban.personCalls);
        assertEquals(List.of(douban.credit), repository.people(scope, "zh-CN"));
        assertEquals(douban.profile, repository.person(scope, douban.ref, "zh-CN"));
        assertNotNull(repository.personPhotos(scope, douban.ref, ""));
        assertNotNull(repository.personWorks(scope, douban.ref, ""));
        int calls = douban.calls;
        assertNull(repository.person(scope, tmdb.ref, ""));
        assertNull(repository.person(scope, new Ref(Source.DOUBAN, douban.ref.id(), EntityKind.COMPANY), ""));
        assertNull(repository.person(scope, new Ref(Source.DOUBAN, "999", EntityKind.PERSON), ""));
        assertEquals(calls, douban.calls);
    }

    @Test public void duplicateNativeIdsRetainKindAndSourceIdentity() throws Exception {
        Ref company = new Ref(Source.BANGUMI, "7", EntityKind.COMPANY);
        Ref group = new Ref(Source.BANGUMI, "7", EntityKind.GROUP);
        bangumi.credits = List.of(bangumi.credit, new Credit(company,"Company","producer",""), new Credit(group,"Group","music",""));
        Scope bgm = repository.resolvePeopleScope(RESOURCE, Source.BANGUMI, QUERY);
        assertEquals(3, repository.people(bgm, "").size());
        bangumi.profile = new Person(company,"Company","",null,"");
        assertEquals(company, repository.person(bgm, company, "").ref());
        assertNull(repository.person(bgm, douban.ref, ""));
    }

    @Test public void policyRevisionAbaAndAvailabilityGateAllAccess() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        repository.people(scope, "");
        revision.addAndGet(2);
        assertFalse(repository.peopleCurrent(scope));
        assertNull(repository.person(scope,douban.ref,""));
        scope = scope();
        assertNotNull(scope);
        disabled.add(Source.DOUBAN);
        assertFalse(repository.peopleCurrent(scope));
        assertNull(repository.people(scope,""));
        disabled.clear();
        scope = scope();
        rules = rules.withRule(Field.PEOPLE, new Rule(Mode.PRIORITY,List.of(Origin.TMDB)));
        assertFalse(repository.peopleCurrent(scope));
    }

    @Test public void pinAbaInvalidatesAndClearCacheDuringSearchIsNotReused() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        repository.pin(RESOURCE, tmdb.subject);
        repository.clear(RESOURCE);
        assertFalse(repository.peopleCurrent(scope));
        douban.after = repository::clearCache;
        assertNull(scope());
        douban.after = () -> {};
        int searches = douban.searchCalls;
        assertNotNull(scope());
        assertEquals(searches + 1, douban.searchCalls);
    }

    @Test public void clearCacheDuringEachPeopleIoRejectsResponseWithoutReuse() throws Exception {
        for (int section = 0; section < 4; section++) {
            Scope scope = scope();
            assertNotNull(scope);
            if (section != 0) repository.people(scope, "");
            douban.after = repository::clearCache;
            Object result = switch (section) {
                case 0 -> repository.people(scope, "");
                case 1 -> repository.person(scope, douban.ref, "");
                case 2 -> repository.personPhotos(scope, douban.ref, "");
                default -> repository.personWorks(scope, douban.ref, "");
            };
            assertNull(result);
            assertFalse(repository.peopleCurrent(scope));
            douban.after = () -> {};
            Scope fresh = scope();
            int calls = douban.calls;
            assertNotNull(repository.people(fresh, ""));
            assertEquals(calls + 1, douban.calls);
        }
    }

    @Test public void nullWrongSourceAndWrongIdentityPayloadsAreErrors() throws Exception {
        douban.candidates = null;
        assertThrows(IllegalArgumentException.class, this::scope);
        douban.candidates = List.of(candidate(tmdb.subject));
        assertThrows(IllegalArgumentException.class, this::scope);
        douban.candidates = List.of(candidate(douban.subject));
        Scope scope = scope();
        assertNotNull(scope);
        douban.credits = null;
        assertThrows(IllegalArgumentException.class, () -> repository.people(scope,""));
        douban.credits = List.of(tmdb.credit);
        assertThrows(IllegalArgumentException.class, () -> repository.people(scope,""));
        douban.credits = List.of(douban.credit);
        repository.people(scope, "");
        douban.profile = tmdb.profile;
        assertThrows(IllegalArgumentException.class, () -> repository.person(scope,douban.ref,""));
        douban.profile = null;
        assertThrows(IllegalArgumentException.class, () -> repository.person(scope,douban.ref,""));
        douban.photos = null;
        assertThrows(IllegalArgumentException.class, () -> repository.personPhotos(scope,douban.ref,""));
        douban.works = new Works(List.of(new Work(Source.TMDB,"1","movie","wrong", "",2023,"","")),true);
        assertThrows(IllegalArgumentException.class, () -> repository.personWorks(scope,douban.ref,""));
        douban.works = null;
        assertThrows(IllegalArgumentException.class, () -> repository.personWorks(scope,douban.ref,""));
        douban.error = new IOException("offline");
        assertThrows(IOException.class, () -> repository.person(scope,douban.ref,""));
    }

    @Test public void scopeStateIsBoundedAndPeopleAreNotEager() throws Exception {
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        repository.resolvePhotos(RESOURCE, QUERY, null);
        assertEquals(0, tmdb.peopleCalls + douban.peopleCalls + bangumi.peopleCalls);
        Scope first = scope();
        for (int i = 0; i < 128; i++)
            assertNotNull(repository.resolvePeopleScope(new Resource("cfg", "site", "item" + i), Source.DOUBAN, QUERY));
        assertFalse(repository.peopleCurrent(first));
    }

    @Test public void photoNormalizationDoesNotSilentlyTruncateACompleteResult() {
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < 30; i++) urls.add("https://image/" + i);
        Photos photos = new Photos(urls, true);
        assertEquals(30, photos.items().size());
        assertTrue(photos.complete());
        urls.clear();
        assertEquals(30, photos.items().size());
        assertThrows(UnsupportedOperationException.class, () -> photos.items().clear());
    }

    @Test public void oldSearchCannotReplaceNewerScope() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var result = new java.util.concurrent.FutureTask<Scope>(this::scope);
        Thread worker = new Thread(result, "old-people-search");
        douban.after = () -> {
            if (Thread.currentThread() != worker) return;
            started.countDown();
            try { assertTrue(release.await(3, java.util.concurrent.TimeUnit.SECONDS)); }
            catch (InterruptedException e) { throw new AssertionError(e); }
        };
        worker.start();
        try {
            assertTrue(started.await(3, java.util.concurrent.TimeUnit.SECONDS));
            Scope fresh = scope();
            assertNotNull(fresh);
            release.countDown();
            assertNull(result.get(3, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(repository.peopleCurrent(fresh));
        } finally {
            release.countDown();
            worker.join(3000);
        }
    }

    @Test public void reloadRevokesRefsAndRejectsInflightDetailAndList() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        repository.people(scope, "");
        douban.after = () -> {
            douban.after = () -> {};
            try { repository.people(scope, ""); }
            catch (Exception e) { throw new AssertionError(e); }
        };
        assertNull(repository.person(scope, douban.ref, ""));
        douban.after = () -> {
            douban.after = () -> {};
            try { repository.people(scope, ""); }
            catch (Exception e) { throw new AssertionError(e); }
        };
        assertNull(repository.people(scope, ""));
        douban.credits = List.of();
        assertEquals(List.of(), repository.people(scope, ""));
        int calls = douban.calls;
        assertNull(repository.person(scope, douban.ref, ""));
        assertEquals(calls, douban.calls);
    }

    @Test public void invalidatedErrorResponseIsSuppressedAndNeverCached() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        repository.people(scope, "");
        douban.error = new IOException("response after disposal");
        douban.after = repository::clearCache;
        assertNull(repository.person(scope, douban.ref, ""));
        douban.error = null;
        douban.after = () -> {};
        Scope fresh = scope();
        repository.people(fresh, "");
        assertEquals(douban.profile, repository.person(fresh, douban.ref, ""));
        assertEquals(2, douban.personCalls);
    }

    @Test public void policyChangesDuringIoDiscardResponse() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        repository.people(scope, "");
        douban.after = () -> revision.addAndGet(2);
        assertNull(repository.personPhotos(scope, douban.ref, ""));
        assertFalse(repository.peopleCurrent(scope));
        douban.after = () -> {};
        Scope fresh = scope();
        repository.people(fresh, "");
        douban.after = () -> disabled.add(Source.DOUBAN);
        assertNull(repository.personWorks(fresh, douban.ref, ""));
    }

    @Test public void failedCreditsReloadDoesNotAuthorizeOldRefs() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        repository.people(scope, "");
        douban.credits = null;
        assertThrows(IllegalArgumentException.class, () -> repository.people(scope, ""));
        int calls = douban.calls;
        assertNull(repository.person(scope, douban.ref, ""));
        assertEquals(calls, douban.calls);
    }

    @Test public void cancellationHasNoIoAndInterruptedProviderReturnsNull() throws Exception {
        Scope scope = scope();
        assertNotNull(scope);
        int calls = douban.calls;
        Thread.currentThread().interrupt();
        try {
            assertFalse(repository.peopleAvailable(RESOURCE));
            assertNull(repository.people(scope, ""));
            assertNull(scope());
            assertEquals(calls, douban.calls);
        } finally { Thread.interrupted(); }
        douban.error = new InterruptedException("stop");
        try {
            assertNull(scope());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }

    @Test public void crossSourceSnapshotRefreshCannotResurrectAnOldScope() throws Exception {
        repository.pin(RESOURCE, tmdb.subject);
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        Scope scope = scope();
        assertNotNull(scope);
        repository.people(scope, "");
        douban.after = () -> repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        assertNull(repository.person(scope, douban.ref, ""));
        assertFalse(repository.peopleCurrent(scope));
        douban.after = () -> {};
        assertNotNull(scope());
    }

    @Test public void scopeSearchDoesNotUseEagerCandidateCacheOrFallback() throws Exception {
        assertFalse(repository.search(RESOURCE, Source.DOUBAN, QUERY).isEmpty());
        douban.candidates = List.of();
        assertNull(scope());
        assertEquals(1, douban.searchCalls);
        assertEquals(0, tmdb.searchCalls + bangumi.searchCalls);
        douban.available = Availability.NOT_CONFIGURED;
        assertNull(scope());
        assertEquals(1, douban.searchCalls);
    }

    private Scope scope() throws Exception { return repository.resolvePeopleScope(RESOURCE, Source.DOUBAN, QUERY); }
    private static Candidate candidate(Identity identity) { return new Candidate(identity, QUERY.title(), QUERY.year(), ""); }

    private static final class Fixture implements MetadataProvider {
        final Source source;
        final Identity subject;
        final Ref ref;
        final Credit credit;
        List<Candidate> candidates;
        List<Credit> credits;
        Person profile;
        Photos photos = new Photos(List.of(), true);
        Works works = new Works(List.of(), false);
        Availability available = Availability.AVAILABLE;
        DetailMetadata metadata = new DetailMetadata(QUERY.title(),"","","",2023,"","","","",null);
        Runnable after = () -> {};
        Exception error;
        Query lastQuery;
        int calls, searchCalls, peopleCalls, personCalls;
        Fixture(Source source) {
            this.source = source;
            subject = new Identity(source, MediaType.MOVIE, "31");
            ref = new Ref(source, "7", EntityKind.PERSON);
            credit = new Credit(ref, "Actor", "Role", "");
            credits = List.of(credit);
            profile = new Person(ref,"Actor","Bio",List.of(),"");
            candidates = List.of(candidate(subject));
        }
        public Source source() { return source; }
        public Availability availability(Resource resource) { return available; }
        public List<Candidate> search(Resource resource, Query query) { return candidates; }
        public DetailMetadata detail(Resource resource, Identity identity, String language) { return metadata; }
        public List<Candidate> searchPeople(Resource resource, Query query) throws Exception {
            searchCalls++; lastQuery = query; call(); return candidates;
        }
        public List<Credit> people(Resource resource, Identity identity, String language) throws Exception {
            peopleCalls++; call(); return credits;
        }
        public Person person(Resource resource, Ref ref, String language) throws Exception {
            personCalls++; call(); return profile;
        }
        public Photos personPhotos(Resource resource, Ref ref, String language) throws Exception { call(); return photos; }
        public Works personWorks(Resource resource, Ref ref, String language) throws Exception { call(); return works; }
        private void call() throws Exception { calls++; after.run(); if (error != null) throw error; }
    }
}
