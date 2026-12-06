package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataComments.*;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import org.junit.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.*;
import static org.junit.Assert.*;

public class MetadataCommentsCoreTest {
    private static final Resource RESOURCE = new Resource("cfg", "site", "9");
    private static final Query QUERY = new Query("评论电影", 2023, MediaType.MOVIE, "zh-CN");
    private Identity pin;
    private final CommentFixture douban = new CommentFixture(Source.DOUBAN);
    private final CommentFixture bangumi = new CommentFixture(Source.BANGUMI);
    private final AtomicLong revision = new AtomicLong();
    private final AtomicLong now = new AtomicLong();
    private final Clock clock = new Clock() {
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        public Instant instant() { return Instant.ofEpochMilli(now.get()); }
    };
    private boolean enabled = true;
    private MetadataFieldRules rules = MetadataFieldRules.defaults();
    private final MetadataRepository repository = new MetadataRepository(List.of(douban,bangumi), new MetadataRepository.Bindings() {
        public Identity get(Resource resource) { return pin; }
        public void put(Resource resource, Identity identity) { pin=identity; }
        public void clear(Resource resource) { pin=null; }
    }, ignored -> enabled, clock, () -> rules, revision::get);

    @Test public void commentsRuleDefaultsToDoubanOnlyAndEmptyMeansOff() throws Exception {
        var field=MetadataFieldRules.Field.COMMENTS;
        assertEquals(Mode.AGGREGATE, rules.rule(field).mode());
        assertEquals(List.of(Origin.DOUBAN),rules.rule(field).order());
        assertFalse(MetadataFieldRules.supports(field,Origin.TMDB));
        assertFalse(MetadataFieldRules.supports(field,Origin.BANGUMI));
        assertFalse(MetadataFieldRules.supports(field,Origin.SOURCE));
        rules=rules.withRule(field,new Rule(Mode.AGGREGATE,List.of()));
        assertTrue(rules.rule(field).order().isEmpty());
        assertEquals(MetadataFieldRules.defaults(),MetadataFieldRules.fromJson(rules.toJson()).withRule(field,MetadataFieldRules.defaults().rule(field)));
    }

    @Test public void onlyAlreadyConfirmedIdentityCanDriveComments() throws Exception {
        var comments=repository.resolveCommentsIdentity(RESOURCE,QUERY);
        assertEquals(new Identity(Source.DOUBAN,MediaType.MOVIE,"301"),comments);
        assertEquals(1,douban.searchCalls);
        pin=new Identity(Source.BANGUMI,MediaType.TV,"92");
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        pin=new Identity(Source.TMDB,MediaType.MOVIE,"22");
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        pin=new Identity(Source.DOUBAN,MediaType.MOVIE,"444");
        try { assertEquals(pin,repository.resolveCommentsIdentity(RESOURCE,QUERY)); } catch (Exception e) { throw new AssertionError(e); }
        rules=rules.withRule(MetadataFieldRules.Field.COMMENTS,new Rule(Mode.AGGREGATE,List.of()));
        int before=douban.searchCalls;
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        assertEquals(before,douban.searchCalls);
    }

    @Test public void unknownRawTypeCanUseOnlyAnExactUniqueTypedDoubanResult() throws Exception {
        Query unknown = new Query(QUERY.title(), QUERY.year(), MediaType.UNKNOWN, QUERY.language());
        assertEquals(new Identity(Source.DOUBAN, MediaType.MOVIE, "301"), repository.resolveCommentsIdentity(RESOURCE, unknown));
        assertEquals(1, douban.searchCalls);
        assertEquals(unknown, douban.lastQuery);
    }

    @Test public void unknownRawTypeReusesOnlyFreshResourceAndPolicyScopedEvidence() throws Exception {
        Query unknown = new Query(QUERY.title(), QUERY.year(), MediaType.UNKNOWN, QUERY.language());
        Identity matched = repository.resolveCommentsIdentity(RESOURCE, unknown);
        assertNotNull(matched);
        assertEquals(matched, repository.resolveCommentsIdentity(RESOURCE, unknown));
        assertEquals(1, douban.searchCalls);
        revision.incrementAndGet();
        assertEquals(matched, repository.resolveCommentsIdentity(RESOURCE, unknown));
        assertEquals(2, douban.searchCalls);
        assertEquals(matched, repository.resolveCommentsIdentity(new Resource("other", "site", "9"), unknown));
        assertEquals(3, douban.searchCalls);
        now.addAndGet(Duration.ofHours(2).toMillis());
        douban.candidates = List.of();
        assertNull(repository.resolveCommentsIdentity(RESOURCE, unknown));
        assertNull(repository.comments(RESOURCE, matched, Kind.SHORT, 0, unknown.language()));
    }

    @Test public void unknownRawTypeRejectsAmbiguousWrongAndUntypedDoubanResults() throws Exception {
        Query unknown = new Query(QUERY.title(), QUERY.year(), MediaType.UNKNOWN, QUERY.language());
        Identity first = new Identity(Source.DOUBAN, MediaType.TV, "301");
        Identity second = new Identity(Source.DOUBAN, MediaType.MOVIE, "302");
        douban.candidates = List.of(new Candidate(first, unknown.title(), unknown.year() + 1, ""));
        assertNull(repository.resolveCommentsIdentity(RESOURCE, unknown));
        repository.clearCache();
        douban.candidates = List.of(new Candidate(first, unknown.title() + "续", unknown.year(), ""));
        assertNull(repository.resolveCommentsIdentity(RESOURCE, unknown));
        repository.clearCache();
        douban.candidates = List.of(new Candidate(new Identity(Source.DOUBAN, MediaType.UNKNOWN, "303"), unknown.title(), unknown.year(), ""));
        assertNull(repository.resolveCommentsIdentity(RESOURCE, unknown));
        repository.clearCache();
        douban.candidates = List.of(new Candidate(first, unknown.title(), unknown.year(), ""),
                new Candidate(second, unknown.title(), unknown.year(), ""));
        assertNull(repository.resolveCommentsIdentity(RESOURCE, unknown));
    }

    @Test public void commentsOnlyLoadsPinnedNonDoubanSnapshotBeforeMatching() throws Exception {
        for (Field field : Field.values()) {
            rules = rules.withRule(field, field == Field.COMMENTS
                    ? new Rule(Mode.AGGREGATE, List.of(Origin.DOUBAN))
                    : new Rule(Mode.PRIORITY, List.of()));
        }
        pin = new Identity(Source.BANGUMI, MediaType.TV, "92");
        bangumi.metadata = new DetailMetadata("Chosen show", "", "", "", 2026, "", "", "", "", null);
        douban.candidates = List.of(new Candidate(new Identity(Source.DOUBAN, MediaType.TV, "301"), "Chosen show", 2026, ""));
        Query unknown = new Query("untrusted raw title", 0, MediaType.UNKNOWN, QUERY.language());

        assertEquals(new Identity(Source.DOUBAN, MediaType.TV, "301"), repository.resolveCommentsIdentity(RESOURCE, unknown));
        assertEquals(1, bangumi.detailCalls);
        assertEquals("Chosen show", douban.lastQuery.title());
        assertEquals(2026, douban.lastQuery.year());
        assertEquals(MediaType.TV, douban.lastQuery.type());
        assertEquals(1, douban.searchCalls);
    }

    @Test public void commentsOnlySnapshotCannotSurviveBindingOrPolicyChangesWhileLoading() throws Exception {
        pin = new Identity(Source.BANGUMI, MediaType.TV, "92");
        bangumi.metadata = new DetailMetadata("Chosen show", "", "", "", 2026, "", "", "", "", null);
        bangumi.onDetail = () -> pin = new Identity(Source.BANGUMI, MediaType.TV, "93");
        assertNull(repository.resolveCommentsIdentity(RESOURCE, QUERY));
        assertEquals(1, bangumi.detailCalls);
        assertEquals(0, douban.searchCalls);
        repository.clearCache();
        bangumi.onDetail = revision::incrementAndGet;
        assertNull(repository.resolveCommentsIdentity(RESOURCE, QUERY));
        assertEquals(2, bangumi.detailCalls);
        assertEquals(0, douban.searchCalls);
    }

    @Test public void pagesDeduplicateIdentityAndUseRawCountForNextOffset() throws Exception {
        var first=page(List.of(entry("11","one"),entry("11","duplicate")),18,0,2);
        assertEquals(List.of("11"),first.entries().stream().map(Entry::id).toList());
        assertEquals(2,first.nextOffset());
        assertTrue(first.hasMore());
        var filtered=page(List.of(),18,5,5);
        assertEquals(10,filtered.nextOffset());
        assertTrue(filtered.hasMore());
        var stalled=page(List.of(),18,5,0);
        assertFalse("An empty raw page must not create infinite More",stalled.hasMore());
    }

    @Test public void commentsPreserveRawSourceRatingsSafeLinksAndSeparateReviewAbstract() throws Exception {
        var shortEntry=new Entry(Source.DOUBAN,Kind.SHORT,"1","","评论原文","甲",4.0,5,"2026-12-03",17,0,"https://movie.douban.com/subject/9/");
        var longReview=new Entry(Source.DOUBAN,Kind.REVIEW,"2","标题","影评摘要","乙",0,5,"",0,3,"https://m.douban.com/review/2/");
        assertEquals(4.0,shortEntry.rating(),0); assertEquals(5,shortEntry.ratingScale());
        assertEquals(17,shortEntry.votes()); assertEquals("",longReview.date());
        assertEquals(0,longReview.rating(),0); assertEquals(3,longReview.replies());
        assertEquals(Kind.SHORT,shortEntry.kind()); assertEquals(Kind.REVIEW,longReview.kind());
        assertNull(entryWithLink("javascript:alert(1)").safeExternalUri());
        assertNull(entryWithLink("https://evil.example/redirect").safeExternalUri());
        assertNull(entryWithLink("https://u@movie.douban.com/review/1/").safeExternalUri());
        assertNotNull(shortEntry.safeExternalUri());
        assertFalse(MetadataComments.plainText("one<b>two</b> &amp; three").contains("<b>"));
        assertEquals("one two & three",MetadataComments.plainText("one<b>two</b> &amp; three"));
    }

    @Test public void allCommentCollectionsAndTextAreImmutable() throws Exception {
        List<Entry> entries=new ArrayList<>(List.of(entry("1","text")));
        Page page=page(entries,1,1,5); entries.clear();
        assertEquals(1,page.entries().size());
        assertThrows(UnsupportedOperationException.class,()->page.entries().clear());
    }
    @Test public void linksRejectPortSpoofControlsAndMalformedHosts() throws Exception {
        for (String url : List.of("https://douban.com.evil/review/1", "https://evil-douban.com/",
                "https://movie.douban.com:8443/", "https://movie.douban.com:80/",
                "https://movie.douban.com./", "https://a..douban.com/", "https://movie.douban.com/\\evil",
                "https://movie.douban.com/\n", "https://movie.douban.com/%0aevil")) {
            assertNull(url, entryWithLink(url).safeExternalUri());
        }
        assertNotNull(entryWithLink("http://douban.com:80/review/1/").safeExternalUri());
        assertNotNull(entryWithLink("https://movie.douban.com:443/review/1/").safeExternalUri());
        assertEquals("<hello> \"ok\" 'x' © 中", MetadataComments.plainText("&lt;hello&gt; &quot;ok&quot; &#39;x&#39; &copy; &#x4e2d;"));
        assertEquals("before after", MetadataComments.plainText("before<script>alert(1)</script><style>.x{}</style>after"));
    }

    @Test public void positivePagesCacheButEmptyFilteredAndErrorsDoNot() throws Exception {
        Identity id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
        assertNotNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
        assertNotNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
        assertEquals(1,douban.commentCalls);
        repository.clearCache(); id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
        douban.page=new Page(Kind.SHORT,List.of(),0,0,0);
        assertEquals(0,repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN").rawCount());
        repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN");
        assertEquals(3,douban.commentCalls);
        douban.page=new Page(Kind.SHORT,List.of(),20,0,5);
        assertTrue(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN").hasMore());
        repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN");
        assertEquals(5,douban.commentCalls);
        douban.failure=new IOException("cooldown");
        final Identity resolved=id;
        assertThrows(IOException.class,()->repository.comments(RESOURCE,resolved,Kind.SHORT,0,"zh-CN"));
        douban.failure=null; douban.page=null;
        assertNotNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
        assertEquals(7,douban.commentCalls);
    }

    @Test public void pageScopeAndResourceIsolationAreStrict() throws Exception {
        Identity id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
        Resource other=new Resource("other","site","9");
        assertNull(repository.comments(other,id,Kind.SHORT,0,"zh-CN"));
        assertEquals(id,repository.resolveCommentsIdentity(other,QUERY));
        assertEquals(2,douban.searchCalls);
        repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN");
        repository.comments(other,id,Kind.SHORT,0,"zh-CN");
        assertEquals(2,douban.commentCalls);
        repository.clearCache(); id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
        douban.page=new Page(Kind.REVIEW,List.of(entry("1","body")),1,0,1);
        final Identity resolved=id;
        assertThrows(IllegalArgumentException.class,()->repository.comments(RESOURCE,resolved,Kind.SHORT,0,"zh-CN"));
        douban.page=new Page(Kind.SHORT,List.of(new Entry(Source.BANGUMI,Kind.SHORT,"1","","body","",0,5,"",0,0,"")),1,0,1);
        assertThrows(IllegalArgumentException.class,()->repository.comments(RESOURCE,resolved,Kind.SHORT,0,"zh-CN"));
        douban.page=new Page(Kind.SHORT,List.of(entry("1","body")),1,5,1);
        assertThrows(IllegalArgumentException.class,()->repository.comments(RESOURCE,resolved,Kind.SHORT,0,"zh-CN"));
        assertNull(repository.comments(RESOURCE,new Identity(Source.DOUBAN,MediaType.TV,"301"),Kind.SHORT,0,"zh-CN"));
        assertNull(repository.comments(RESOURCE,new Identity(Source.BANGUMI,MediaType.MOVIE,"301"),Kind.SHORT,0,"zh-CN"));
    }

    @Test public void cancelledStaleDisabledPolicyChangedAndReboundPagesNeverCache() throws Exception {
        for (int action=0;action<5;action++) {
            repository.clearCache(); pin=null; enabled=true; rules=MetadataFieldRules.defaults();
            Identity id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
            final int current=action;
            douban.afterComments=()-> {
                switch (current) {
                    case 0 -> Thread.currentThread().interrupt();
                    case 1 -> repository.clearCache();
                    case 2 -> enabled=false;
                    case 3 -> rules=rules.withRule(Field.COMMENTS,new Rule(Mode.AGGREGATE,List.of()));
                    case 4 -> pin=new Identity(Source.DOUBAN,MediaType.MOVIE,"999");
                }
            };
            assertNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
            Thread.interrupted(); enabled=true; rules=MetadataFieldRules.defaults(); pin=null; douban.afterComments=()->{};
            repository.resolveCommentsIdentity(RESOURCE,QUERY);
            int before=douban.commentCalls;
            assertNotNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
            assertEquals(before+1,douban.commentCalls);
        }
    }

    @Test public void identityResolutionRechecksPolicyAndBindingAfterSearch() throws Exception {
        douban.afterSearch=()->rules=rules.withRule(Field.COMMENTS,new Rule(Mode.AGGREGATE,List.of()));
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        rules=MetadataFieldRules.defaults(); repository.clearCache();
        douban.afterSearch=()->pin=new Identity(Source.DOUBAN,MediaType.MOVIE,"999");
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
    }

    @Test public void strictMatchesAndVerifiedSelectedSnapshotNeverUseOldQuery() throws Exception {
        assertNull(repository.resolveCommentsIdentity(RESOURCE,new Query(QUERY.title(),0,MediaType.UNKNOWN,"zh-CN")));
        douban.candidates=List.of(new Candidate(new Identity(Source.DOUBAN,MediaType.TV,"301"),QUERY.title(),QUERY.year(),""));
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        repository.clearCache();
        douban.candidates=List.of(new Candidate(new Identity(Source.DOUBAN,MediaType.MOVIE,"301"),QUERY.title(),QUERY.year(),""),new Candidate(new Identity(Source.DOUBAN,MediaType.MOVIE,"302"),QUERY.title(),QUERY.year(),""));
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        repository.clearCache(); douban.candidates=null;
        pin=new Identity(Source.BANGUMI,MediaType.MOVIE,"92");
        bangumi.metadata=new DetailMetadata("Confirmed title","","","",2021,"","","","",null);
        repository.resolve(RESOURCE,QUERY,DetailMetadata.EMPTY,null);
        assertEquals(new Identity(Source.DOUBAN,MediaType.MOVIE,"301"),repository.resolveCommentsIdentity(RESOURCE,QUERY));
        assertEquals("Confirmed title",douban.lastQuery.title()); assertEquals(2021,douban.lastQuery.year());
        int before=douban.searchCalls;
        assertEquals(new Identity(Source.DOUBAN,MediaType.MOVIE,"301"),repository.resolveCommentsIdentity(new Resource("another","site","9"),QUERY));
        assertEquals(before+1,douban.searchCalls);
        pin=new Identity(Source.BANGUMI,MediaType.MOVIE,"93");
        bangumi.metadata=DetailMetadata.EMPTY;
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
    }

    @Test public void unavailableAndInterruptedRequestsDoNoWorkOrEagerComments() throws Exception {
        enabled=false; assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY)); assertEquals(0,douban.searchCalls);
        enabled=true; douban.available=Availability.SITE_DISABLED;
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY)); assertEquals(0,douban.searchCalls);
        douban.available=Availability.AVAILABLE;
        Thread.currentThread().interrupt();
        try { assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY)); } finally { Thread.interrupted(); }
        repository.resolve(RESOURCE,QUERY,DetailMetadata.EMPTY,null); repository.resolvePhotos(RESOURCE,QUERY,null);
        assertEquals(0,douban.commentCalls);
        Identity id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
        douban.failure=new InterruptedException("cancelled");
        try { assertThrows(InterruptedException.class,()->repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN")); assertTrue(Thread.currentThread().isInterrupted()); }
        finally { Thread.interrupted(); }
    }

    @Test public void latestResolutionWinsAndPinTransitionsInvalidateInFlight() throws Exception {
        douban.afterSearch=()-> {
            douban.afterSearch=()->{};
            pin=new Identity(Source.DOUBAN,MediaType.MOVIE,"999");
            try { assertEquals(pin,repository.resolveCommentsIdentity(RESOURCE,QUERY)); }
            catch (Exception e) { throw new AssertionError(e); }
            pin=null;
        };
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        repository.clearCache();
        Identity id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
        douban.afterComments=()-> {
            assertTrue(repository.pin(RESOURCE,new Identity(Source.DOUBAN,MediaType.MOVIE,"999")));
            repository.clear(RESOURCE);
        };
        assertNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
    }

    @Test public void defaultProviderDoesNotPretendUnsupportedCommentsAreEmpty() throws Exception {
        MetadataProvider provider=new MetadataProvider() {
            public Source source(){return Source.DOUBAN;}
            public List<Candidate> search(Resource r,Query q){return List.of();}
            public DetailMetadata detail(Resource r,Identity i,String l){return null;}
        };
        assertThrows(UnsupportedOperationException.class,()->provider.comments(RESOURCE,new Identity(Source.DOUBAN,MediaType.MOVIE,"1"),Kind.SHORT,0,""));
    }

    @Test public void availabilityGateIsAuthoritativeAndDoesNoIo() throws Exception {
        assertTrue(repository.commentsAvailable(RESOURCE));
        assertFalse(repository.commentsAvailable(null));
        assertFalse(repository.commentsAvailable(new Resource("","","")));
        enabled=false; assertFalse(repository.commentsAvailable(RESOURCE)); enabled=true;
        for (Availability state:List.of(Availability.DISABLED,Availability.NOT_CONFIGURED,Availability.SITE_DISABLED)) {
            douban.available=state; assertFalse(repository.commentsAvailable(RESOURCE));
        }
        douban.available=Availability.AVAILABLE;
        rules=rules.withRule(Field.COMMENTS,new Rule(Mode.AGGREGATE,List.of()));
        assertFalse(repository.commentsAvailable(RESOURCE));
        rules=MetadataFieldRules.defaults();
        Thread.currentThread().interrupt();
        try { assertFalse(repository.commentsAvailable(RESOURCE)); } finally { Thread.interrupted(); }
        assertEquals(0,douban.searchCalls); assertEquals(0,douban.commentCalls);
    }

    @Test public void policyRoundTripsRejectInFlightResolutionPagesAndCachedPages() throws Exception {
        for (int field=0;field<2;field++) {
            final boolean changeField=field==1;
            Runnable roundTrip=()-> {
                if (changeField) {
                    rules=rules.withRule(Field.COMMENTS,new Rule(Mode.AGGREGATE,List.of())); revision.incrementAndGet();
                    rules=MetadataFieldRules.defaults(); revision.incrementAndGet();
                } else {
                    enabled=false; revision.incrementAndGet(); enabled=true; revision.incrementAndGet();
                }
            };
            repository.clearCache(); douban.afterSearch=roundTrip;
            assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
            douban.afterSearch=()->{};
            Identity id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
            douban.afterComments=roundTrip;
            assertNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
            douban.afterComments=()->{};
            id=repository.resolveCommentsIdentity(RESOURCE,QUERY);
            int before=douban.commentCalls;
            assertNotNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
            assertEquals(before+1,douban.commentCalls);
            roundTrip.run();
            assertNull(repository.comments(RESOURCE,id,Kind.SHORT,0,"zh-CN"));
            assertEquals(before+1,douban.commentCalls);
        }
    }

    @Test public void identitySearchErrorsPropagateAndInterruptStatusIsPreserved() throws Exception {
        douban.searchFailure=new IOException("rate limited");
        assertThrows(IOException.class,()->repository.resolveCommentsIdentity(RESOURCE,QUERY));
        douban.searchFailure=new InterruptedException("cancelled");
        try {
            assertThrows(InterruptedException.class,()->repository.resolveCommentsIdentity(RESOURCE,QUERY));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
        douban.searchFailure=null; douban.candidates=List.of();
        assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
        assertEquals(3,douban.searchCalls);
    }

    @Test public void invalidatedSearchCandidatesNeverPoisonNextIdentityResolution() throws Exception {
        for (int action=0;action<3;action++) {
            repository.clearCache();
            Identity first=new Identity(Source.DOUBAN,MediaType.MOVIE,"301");
            Identity fresh=new Identity(Source.DOUBAN,MediaType.MOVIE,"302");
            douban.candidates=List.of(new Candidate(first,QUERY.title(),QUERY.year(),""));
            final int current=action;
            douban.afterSearch=()-> {
                switch (current) {
                    case 0 -> revision.addAndGet(2);
                    case 1 -> repository.clearCache();
                    case 2 -> { repository.pin(RESOURCE,first); repository.clear(RESOURCE); }
                }
            };
            int before=douban.searchCalls;
            assertNull(repository.resolveCommentsIdentity(RESOURCE,QUERY));
            douban.afterSearch=()->{};
            douban.candidates=List.of(new Candidate(fresh,QUERY.title(),QUERY.year(),""));
            assertEquals(fresh,repository.resolveCommentsIdentity(RESOURCE,QUERY));
            assertEquals(before+2,douban.searchCalls);
        }
    }

    @Test public void verifiedSameQueryReusesUniqueMatchAndPagesAcrossBindings() throws Exception {
        Identity resolved = repository.resolveCommentsIdentity(RESOURCE, QUERY);
        assertNotNull(repository.comments(RESOURCE, resolved, Kind.SHORT, 0, QUERY.language()));
        Identity selected = new Identity(Source.BANGUMI, MediaType.MOVIE, "91");
        bangumi.metadata = new DetailMetadata(QUERY.title(), "", "", "", QUERY.year(), "", "", "", "", null);
        assertTrue(repository.pin(RESOURCE, selected));
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        int before = douban.searchCalls;
        assertEquals(resolved, repository.resolveCommentsIdentity(RESOURCE, QUERY));
        assertEquals("identical verified tuple needs no new search", before, douban.searchCalls);
        assertNotNull(repository.comments(RESOURCE, resolved, Kind.SHORT, 0, QUERY.language()));
        assertEquals("a live page survives the new request scope", 1, douban.commentCalls);
        revision.incrementAndGet();
        assertEquals(resolved, repository.resolveCommentsIdentity(RESOURCE, QUERY));
        assertEquals(before + 1, douban.searchCalls);
        assertNotNull(repository.comments(RESOURCE, resolved, Kind.SHORT, 0, QUERY.language()));
        assertEquals(2, douban.commentCalls);
    }

    @Test public void reconfirmingSamePinDoesNotInvalidateAnInFlightPage() throws Exception {
        Identity selected = new Identity(Source.DOUBAN, MediaType.MOVIE, "301");
        assertTrue(repository.pin(RESOURCE, selected));
        assertEquals(selected, repository.resolveCommentsIdentity(RESOURCE, QUERY));
        douban.afterComments = () -> assertTrue(repository.pin(RESOURCE, selected));
        assertNotNull(repository.comments(RESOURCE, selected, Kind.SHORT, 0, QUERY.language()));
    }

    @Test public void automaticMatchCanBeConfirmedWithoutDroppingInFlightPage() throws Exception {
        Identity matched = repository.resolveCommentsIdentity(RESOURCE, QUERY);
        douban.afterComments = () -> assertTrue(repository.pin(RESOURCE, matched));
        assertNotNull(repository.comments(RESOURCE, matched, Kind.SHORT, 0, QUERY.language()));
        assertEquals(1, douban.commentCalls);
    }

    @Test public void changedTrustedTupleAndLanguageNeverReuseThePreviousMatch() throws Exception {
        Identity selected = new Identity(Source.BANGUMI, MediaType.MOVIE, "91");
        assertTrue(repository.pin(RESOURCE, selected));
        bangumi.metadata = new DetailMetadata(QUERY.title(), "", "", "", QUERY.year(), "", "", "", "", null);
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        assertNotNull(repository.resolveCommentsIdentity(RESOURCE, QUERY));
        int before = douban.searchCalls;
        Query other = new Query(QUERY.title(), QUERY.year(), QUERY.type(), "en");
        assertNotNull(repository.resolveCommentsIdentity(RESOURCE, other));
        assertEquals(before + 1, douban.searchCalls);
        repository.clearCache();
        bangumi.metadata = new DetailMetadata("Changed", "", "", "", 2022, "", "", "", "", null);
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        assertNotNull(repository.resolveCommentsIdentity(RESOURCE, QUERY));
        assertEquals("Changed", douban.lastQuery.title());
        assertEquals(2022, douban.lastQuery.year());
    }

    @Test public void confirmedEvidenceProtectsInFlightPageUntilRefreshedEvidenceChanges() throws Exception {
        Identity selected = new Identity(Source.BANGUMI, MediaType.MOVIE, "91");
        bangumi.metadata = new DetailMetadata(QUERY.title(), "", "", "", QUERY.year(), "", "", "", "", null);
        assertTrue(repository.pin(RESOURCE, selected));
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        now.set(Duration.ofDays(1).toMillis() - 1);
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        repository.clear(RESOURCE);
        Identity matched = repository.resolveCommentsIdentity(RESOURCE, QUERY);
        assertTrue(repository.pin(RESOURCE, selected));
        now.incrementAndGet();
        bangumi.onDetail = () -> {
            try {
                assertNotNull("verified scope must survive an ongoing detail refresh",
                        repository.comments(RESOURCE, matched, Kind.REVIEW, 0, QUERY.language()));
            } catch (Exception e) { throw new AssertionError(e); }
        };
        bangumi.metadata = new DetailMetadata("New title", "", "", "", QUERY.year(), "", "", "", "", null);
        repository.resolve(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
        assertNull("refreshed evidence revoked authorization for the old title",
                repository.comments(RESOURCE, matched, Kind.REVIEW, 0, QUERY.language()));
    }

    private static Page page(List<Entry> entries,int total,int offset,int rawCount) {
        return new Page(Kind.SHORT,entries,total,offset,rawCount);
    }
    private static Entry entry(String id,String text) {
        return new Entry(Source.DOUBAN,Kind.SHORT,id,"",text,"Author",0,5,"",0,0,"https://movie.douban.com/subject/9/");
    }
    private static Entry entryWithLink(String url) {
        return new Entry(Source.DOUBAN,Kind.REVIEW,"1","Title","Abstract","Author",0,5,"",0,0,url);
    }
    private static final class CommentFixture implements MetadataProvider {
        final Source source; int searchCalls,commentCalls,detailCalls; Identity result;
        Query lastQuery; List<Candidate> candidates; Page page; Exception failure,searchFailure;
        Availability available=Availability.AVAILABLE;
        DetailMetadata metadata=DetailMetadata.EMPTY;
        Runnable afterComments=()->{},afterSearch=()->{},onDetail=()->{};
        CommentFixture(Source source){this.source=source;}
        public Source source(){return source;}
        public Availability availability(Resource r){return available;}
        public List<Candidate> search(Resource r,Query q) throws Exception {searchCalls++;if(searchFailure!=null)throw searchFailure;lastQuery=q;result=new Identity(source,MediaType.MOVIE,"301");afterSearch.run();return candidates==null?List.of(new Candidate(result,q.title(),q.year(),"")):candidates;}
        public DetailMetadata detail(Resource r,Identity i,String l){detailCalls++;onDetail.run();return metadata;}
        public Page comments(Resource r,Identity i,Kind k,int offset,String lang) throws Exception {commentCalls++;afterComments.run();if(failure!=null)throw failure;return page==null?new Page(k,List.of(new Entry(Source.DOUBAN,k,"11","","body","",0,5,"",0,0,"")),offset+1,offset,1):page;}
    }
}
