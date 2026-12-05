package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.MetadataComments;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import static org.junit.Assert.assertThrows;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataPeople.CreditKind;
import com.fongmi.android.tv.service.PersonalRecommendationService;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DoubanMetadataProviderTest {
    private static final Resource RESOURCE = new Resource("cfg", "site", "vod-1");

    private static class FakeService extends PersonalRecommendationService {
        FakeService() { super(null, new com.fongmi.android.tv.bean.TmdbConfig()); }
        String commentsBody = "{'interests':[]}";
        String commentsSuggestBody = "[]";
        java.io.IOException commentsSearchError;
        @Override public String loadDoubanCommentsSuggestions(String title) throws java.io.IOException {
            if (commentsSearchError != null) throw commentsSearchError;
            return commentsSuggestBody;
        }
        int commentsCalls;
        boolean commentsTv;
        Kind commentsKind;
        int commentsOffset;
        @Override public String loadDoubanMetadataComments(String id, boolean tv, Kind kind, int offset) {
            commentsCalls++; commentsTv = tv; commentsKind = kind; commentsOffset = offset;
            return commentsBody;
        }
        String suggestBody = "";
        String abstractBody = "";
        String photosBody = "";
        int photosCalls;
        int abstractCalls;
        boolean photosTv;
        String photosId;

        public String loadDoubanMetadataPhotos(String id, boolean isTv) {
            photosCalls++;
            photosId = id;
            photosTv = isTv;
            return photosBody;
        }
        final Map<String, String> snapshots = new HashMap<>();
        int suggestCalls = 0;

        @Override public String loadDoubanMetadataSuggestions(String title) {
            suggestCalls++;
            return suggestBody;
        }

        @Override public String loadDoubanMetadataAbstract(String subjectId) {
            abstractCalls++;
            return abstractBody;
        }

        @Override public void saveDoubanMetadataCandidateSnapshot(String subjectId, String json) {
            if (subjectId != null && json != null && !json.isEmpty()) snapshots.put(subjectId, json);
        }

        @Override public String loadDoubanMetadataCandidateSnapshot(String subjectId) {
            return snapshots.getOrDefault(subjectId, "");
        }
    }

    @Test public void subjectCategoryTakesPrecedenceOverCelebrityProfessions() throws Exception {
        FakeService service = new FakeService() {
            @Override public String loadDoubanPeopleCredits(String id, boolean tv) {
                return """
                        {"subject_id":"123","items":[
                          {"id":"7","type":"celebrity","name":"Actor","roles":["演员","音乐","导演"],
                           "category":"演员","character":"演员 Actress (饰 郑雨)"},
                          {"id":"8","type":"celebrity","name":"Director","roles":["导演","制片人","编剧","演员"],
                           "category":"导演"},
                          {"id":"9","type":"celebrity","name":"Legacy","roles":["编剧"],"category":"未知"}
                        ]}
                        """;
            }
        };
        var credits = new DoubanMetadataProvider(service).people(RESOURCE, new Identity(Source.DOUBAN, MediaType.TV, "123"), "zh");
        assertEquals(List.of(CreditKind.CAST, CreditKind.CREW, CreditKind.CREW), credits.stream().map(c -> c.creditKind()).toList());
        assertEquals(List.of("演员 Actress (饰 郑雨)", "导演", "编剧"), credits.stream().map(c -> c.role()).toList());
    }

    @Test public void searchPreservesResponseCardFieldsWithoutDetailRequests() {
        FakeService service = new FakeService() {
            @Override public String loadDoubanMetadataAbstract(String id) {
                throw new AssertionError("Search must not request detail");
            }
        };
        service.suggestBody = """
                {"subjects":{"items":[{"layout":"subject","target":{"id":"123","title":"Film","type":"movie",
                "year":"2020","card_subtitle":"2020 / 日本 / 剧情","summary":"Search summary",
                "pic":{"normal":"https://img/123.jpg"},"rating":{"value":8.6}}}]}}
                """;
        Candidate candidate = new DoubanMetadataProvider(service)
                .search(RESOURCE, new Query("Film", 2020, MediaType.MOVIE, "zh-CN")).get(0);
        assertEquals("2020 / 日本 / 剧情", candidate.subtitle());
        assertEquals("Search summary", candidate.overview());
        assertEquals("https://img/123.jpg", candidate.poster());
        assertEquals(new DetailMetadata.Rating(Source.DOUBAN, 8.6, 10), candidate.rating());
        assertEquals(1, service.suggestCalls);
    }

    @Test public void candidatesUseResponseAliasesAndTolerateSparseMalformedRatings() {
        Candidate aliased = DoubanMetadataProvider.parseCandidates("""
                [{"id":"123","title":"Film","sub_title":"2020 / Film","intro":"Intro","rate":"7.2"}]
                """).get(0);
        assertEquals("2020 / Film", aliased.subtitle());
        assertEquals("Intro", aliased.overview());
        assertEquals(new DetailMetadata.Rating(Source.DOUBAN, 7.2, 10), aliased.rating());
        for (String rating : List.of("null", "{}", "[]", "true", "0", "-1", "11", "'NaN'",
                "'Infinity'", "{value:'bad'}")) {
            List<Candidate> candidates = DoubanMetadataProvider.parseCandidates(
                    "[{id:'123',title:'Sparse',rating:" + rating + "}]");
            assertEquals(1, candidates.size());
            Candidate candidate = candidates.get(0);
            assertEquals("", candidate.subtitle());
            assertEquals("", candidate.overview());
            assertEquals("", candidate.poster());
            assertNull(candidate.rating());
        }
        assertNull(DoubanMetadataProvider.parseCandidates("[{id:'123',title:'Missing'}]").get(0).rating());
    }

    @Test public void realRepositoryInvalidationCannotResurrectGatewayDiskPage() throws Exception {
        java.lang.reflect.Field blocked = PersonalRecommendationService.class.getDeclaredField("doubanRequestBlockedUntil");
        java.lang.reflect.Field loaded = PersonalRecommendationService.class.getDeclaredField("doubanCooldownLoaded");
        blocked.setAccessible(true); loaded.setAccessible(true);
        blocked.setLong(null, 0); loaded.setBoolean(null, true);
        class Gateway extends PersonalRecommendationService {
            final Map<java.io.File, String> disk = new HashMap<>();
            int calls;
            Runnable invalidate = () -> {};
            Gateway() { super(null, new com.fongmi.android.tv.bean.TmdbConfig()); }
            @Override protected java.io.File doubanCacheDirectory() { return new java.io.File("test-real-comments"); }
            @Override protected String readDoubanCache(java.io.File file, long ttl) { return disk.get(file); }
            @Override protected void writeDoubanCache(java.io.File file, String body) { disk.put(file, body); }
            @Override protected okhttp3.Response executeDoubanRequest(okhttp3.Request request) {
                calls++;
                invalidate.run();
                String body = "{'interests':[{'id':'1','comment':'" + (calls == 1 ? "A" : "B") + "'}]}";
                return new okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("fixture").body(okhttp3.ResponseBody.create(body, okhttp3.MediaType.get("application/json"))).build();
            }
        }
        Gateway gateway = new Gateway();
        Map<Resource, Identity> pins = new HashMap<>();
        com.fongmi.android.tv.metadata.MetadataRepository repository = new com.fongmi.android.tv.metadata.MetadataRepository(
                List.of(new DoubanMetadataProvider(gateway)), new com.fongmi.android.tv.metadata.MetadataRepository.Bindings() {
                    public Identity get(Resource resource) { return pins.get(resource); }
                    public void put(Resource resource, Identity identity) { pins.put(resource, identity); }
                    public void clear(Resource resource) { pins.remove(resource); }
                }, source -> true, java.time.Clock.systemUTC());
        Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "123");
        Query query = new Query("Film", 2020, MediaType.MOVIE, "zh-CN");
        assertTrue(repository.pin(RESOURCE, identity));
        assertEquals(identity, repository.resolveCommentsIdentity(RESOURCE, query));
        gateway.invalidate = repository::clearCache;
        assertNull(repository.comments(RESOURCE, identity, Kind.SHORT, 0, "zh-CN"));
        assertEquals(identity, repository.resolveCommentsIdentity(RESOURCE, query));
        gateway.invalidate = () -> {};
        assertEquals("B", repository.comments(RESOURCE, identity, Kind.SHORT, 0, "zh-CN").entries().get(0).text());
        assertEquals(2, gateway.calls);
        assertTrue(gateway.disk.isEmpty());
    }

    @Test public void commentsIdentityLookupIsStrictAndDoesNotPersistCandidates() throws Exception {
        FakeService service = new FakeService();
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        Query query = new Query("Film", 2020, MediaType.MOVIE, "zh-CN");
        assertTrue(provider.searchComments(RESOURCE, query).isEmpty());
        service.commentsSuggestBody = "[{'id':'123','title':'Film','type':'movie'}]";
        assertEquals(1, provider.searchComments(RESOURCE, query).size());
        assertTrue(service.snapshots.isEmpty());
        for (String body : List.of("", "{}", "[null]")) {
            service.commentsSuggestBody = body;
            assertThrows(java.io.IOException.class, () -> provider.searchComments(RESOURCE, query));
        }
        service.commentsSearchError = new java.io.IOException("offline");
        assertThrows(java.io.IOException.class, () -> provider.searchComments(RESOURCE, query));
        service.commentsSearchError = new PersonalRecommendationService.DoubanRateLimitException();
        assertThrows(PersonalRecommendationService.DoubanRateLimitException.class, () -> provider.searchComments(RESOURCE, query));
        Thread.currentThread().interrupt();
        try { assertThrows(InterruptedException.class, () -> provider.searchComments(RESOURCE, query)); }
        finally { Thread.interrupted(); }
    }

    @Test public void providerCommentsUseKnownTvAndLegacyPathsStaySeparate() throws Exception {
        FakeService service = new FakeService();
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        Identity identity = new Identity(Source.DOUBAN, MediaType.TV, "123");
        provider.comments(RESOURCE, identity, Kind.SHORT, 5, "zh-CN");
        assertTrue(service.commentsTv);
        assertEquals(Kind.SHORT, service.commentsKind);
        assertEquals(5, service.commentsOffset);
        provider.detail(RESOURCE, identity, "");
        provider.photos(RESOURCE, identity, "");
        assertEquals(1, service.commentsCalls);
        assertThrows(Exception.class, () -> provider.comments(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "123"), Kind.SHORT, 0, ""));
        assertThrows(Exception.class, () -> provider.comments(RESOURCE, new Identity(Source.DOUBAN, MediaType.UNKNOWN, "123"), Kind.SHORT, 0, ""));
        assertEquals(1, service.commentsCalls);
    }

    @Test public void commentsPreserveRawCursorFieldsAndOrder() {
        String body = "{'subject':{'id':'123'},'total':90,'interests':[null,"
                + "{'id':'8','comment':'<b>Good</b> &amp; fine','user':{'name':'Alice'},'rating':{'value':4},"
                + "'create_time':'2024-01-02','vote_count':7,'sharing_url':'https://www.douban.com/people/a/status/8/'},"
                + "{'id':'8','comment':'duplicate'},{'id':'9','comment':''},{'id':'10','comment':'Second'}]}";
        MetadataComments.Page page = DoubanMetadataProvider.parseComments(body, "123", Kind.SHORT, 5);
        assertEquals(5, page.rawCount());
        assertEquals(10, page.nextOffset());
        assertEquals(90, page.total());
        assertEquals(2, page.entries().size());
        MetadataComments.Entry first = page.entries().get(0);
        assertEquals("8", first.id());
        assertEquals("Good & fine", first.text());
        assertEquals("Alice", first.author());
        assertEquals(4, first.rating(), 0);
        assertEquals(5, first.ratingScale());
        assertEquals("2024-01-02", first.date());
        assertEquals(7, first.votes());
        assertNotNull(first.safeExternalUri());
    }

    @Test public void reviewsUseOnlyTitleAndAbstractAndValidateLinks() {
        String body = "{'total':20,'reviews':[{'id':'1','title':'Spoilers','abstract':'<p>Preview</p>',"
                + "'content':'NEVER FULL TEXT','user':{'name':'Bob'},'rating':{'value':3},'useful_count':8,"
                + "'comments_count':2,'sharing_url':'https://douban.com.evil/review/1/'}]}";
        MetadataComments.Page page = DoubanMetadataProvider.parseComments(body, "123", Kind.REVIEW, 0);
        assertEquals("Preview", page.entries().get(0).text());
        assertEquals("Spoilers", page.entries().get(0).title());
        assertEquals(8, page.entries().get(0).votes());
        assertEquals(2, page.entries().get(0).replies());
        assertEquals("", page.entries().get(0).url());
        assertTrue(page.hasMore());
    }

    @Test public void commentsRejectInvalidPayloadInsteadOfClaimingEmpty() {
        for (String body : List.of("", "[]", "{broken", "{'interests':{}}", "{'reviews':[]}",
                "{'subject':{'id':'456'},'interests':[]}", "{'subject_id':null,'interests':[]}",
                "{'r':0.5,'interests':[]}", "{'code':403,'interests':[]}",
                "{'message':'captcha required','interests':[]}", "{'msg':'bad request','interests':[]}", "{'interests':[null,{'id':'1','comment':''}]}",
                "{'total':-1,'interests':[]}")) {
            assertThrows(body, Exception.class, () -> DoubanMetadataProvider.parseComments(body, "123", Kind.SHORT, 0));
        }
        MetadataComments.Page empty = DoubanMetadataProvider.parseComments("{'total':0,'interests':[]}", "123", Kind.SHORT, 0);
        assertEquals(0, empty.rawCount());
        assertTrue(empty.entries().isEmpty());
    }

    private static final String LANDSCAPE = "https://img3.doubanio.com/view/photo/l/public/p2930117979.jpg";

    private static String landscapeBody() {
        return "{photos:[{id:'2930117979',owner_uri:'douban://douban.com/tv/36689621',"
                + "image:{large:{url:'" + LANDSCAPE + "',width:1600,height:1200},"
                + "normal:{url:'https://img3.doubanio.com/view/photo/m/public/p2930117979.jpg',width:600,height:450}}}]}";
    }

    private static FakeService artworkService() {
        FakeService service = new FakeService();
        service.suggestBody = "[{id:'36689621',title:'今天是太阳雨',type:'movie',year:'2025',img:'https://img.example/poster.jpg'}]";
        service.abstractBody = "{r:0,subject:{id:'36689621',title:'今天是太阳雨'}}";
        return service;
    }

    private static final Query ARTWORK_QUERY = new Query("今天是太阳雨", 2025, MediaType.MOVIE, "");

    private static Rule artworkRule(Origin... origins) { return new Rule(Mode.PRIORITY, List.of(origins)); }

    private static MetadataFieldRules artworkRules(Origin... backdrop) {
        MetadataFieldRules rules = MetadataFieldRules.defaults();
        for (Field field : Field.values()) rules = rules.withRule(field, artworkRule());
        return rules.withRule(Field.TITLE, artworkRule(Origin.DOUBAN))
                .withRule(Field.POSTER, artworkRule(Origin.DOUBAN))
                .withRule(Field.BACKDROP, artworkRule(backdrop));
    }

    private static MetadataRepository artworkRepository(FakeService service, MetadataFieldRules rules) {
        Map<Resource, Identity> pins = new HashMap<>();
        return new MetadataRepository(List.of(new DoubanMetadataProvider(service)), new MetadataRepository.Bindings() {
            public Identity get(Resource resource) { return pins.get(resource); }
            public void put(Resource resource, Identity identity) { pins.put(resource, identity); }
            public void clear(Resource resource) { pins.remove(resource); }
        }, source -> true, java.time.Clock.fixed(java.time.Instant.EPOCH, java.time.ZoneOffset.UTC), () -> rules);
    }

    @Test public void repositoryTitleOnlyNeverFetchesDisabledArtwork() {
        FakeService service = artworkService(); service.photosBody = landscapeBody();
        MetadataRepository repository = artworkRepository(service, artworkRules());
        DetailMetadata detail = repository.resolve(RESOURCE, ARTWORK_QUERY, DetailMetadata.EMPTY, null);
        assertEquals("今天是太阳雨", detail.title());
        assertEquals("", detail.backdrop());
        assertTrue(repository.resolvePhotos(RESOURCE, ARTWORK_QUERY, null).isEmpty());
        assertEquals(1, service.abstractCalls);
        assertEquals(0, service.photosCalls);
    }

    @Test public void repositoryEarlierBackdropStopsBeforeDoubanPhotos() {
        FakeService service = artworkService(); service.photosBody = landscapeBody();
        MetadataRepository repository = artworkRepository(service, artworkRules(Origin.SOURCE, Origin.DOUBAN));
        DetailMetadata raw = new DetailMetadata("Raw", "", "", "https://img.example/raw.jpg", 2025, "", "", "", "", null);
        assertEquals(raw.backdrop(), repository.resolve(RESOURCE, ARTWORK_QUERY, raw, null).backdrop());
        assertEquals(1, service.abstractCalls);
        assertEquals(0, service.photosCalls);
    }

    @Test public void repositorySelectedDoubanBackdropPreservesKeylessPoster() {
        FakeService service = artworkService(); service.photosBody = landscapeBody();
        DetailMetadata detail = artworkRepository(service, artworkRules(Origin.DOUBAN))
                .resolve(RESOURCE, ARTWORK_QUERY, DetailMetadata.EMPTY, null);
        assertEquals("https://img.example/poster.jpg", detail.poster());
        assertEquals(LANDSCAPE, detail.backdrop());
        assertEquals(1, service.abstractCalls);
        assertEquals(1, service.photosCalls);
    }

    @Test public void repositoryRetriesFailedBackdropWithoutInvalidatingCachedScalarDetail() {
        FakeService service = artworkService();
        MetadataRepository repository = artworkRepository(service, artworkRules(Origin.DOUBAN));
        assertEquals("", repository.resolve(RESOURCE, ARTWORK_QUERY, DetailMetadata.EMPTY, null).backdrop());
        assertEquals(1, service.abstractCalls); assertEquals(1, service.photosCalls);
        service.photosBody = landscapeBody();
        DetailMetadata recovered = repository.resolve(RESOURCE, ARTWORK_QUERY, DetailMetadata.EMPTY, null);
        assertEquals(LANDSCAPE, recovered.backdrop());
        assertEquals("https://img.example/poster.jpg", recovered.poster());
        assertEquals(1, service.abstractCalls); assertEquals(2, service.photosCalls);
    }

    @Test public void repositoryPinnedDoubanCannotFetchExcludedBackdropButGalleryRemainsIndependent() {
        FakeService service = artworkService(); service.photosBody = landscapeBody();
        MetadataRepository repository = artworkRepository(service, artworkRules(Origin.SOURCE)
                .withRule(Field.PHOTOS, artworkRule(Origin.DOUBAN)));
        assertTrue(repository.pin(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "36689621")));
        assertEquals("", repository.resolve(RESOURCE, ARTWORK_QUERY, DetailMetadata.EMPTY, null).backdrop());
        assertEquals(0, service.photosCalls);
        assertEquals(List.of(LANDSCAPE), repository.resolvePhotos(RESOURCE, ARTWORK_QUERY, null));
        assertEquals(1, service.photosCalls);
    }

    @Test public void repositoryRejectsBackdropWhenResolvedScalarSubjectMismatches() {
        FakeService service = artworkService(); service.photosBody = landscapeBody();
        service.abstractBody = "{subject:{id:'123',title:'Wrong'}}";
        assertEquals("", artworkRepository(service, artworkRules(Origin.DOUBAN))
                .resolve(RESOURCE, ARTWORK_QUERY, DetailMetadata.EMPTY, null).backdrop());
        assertEquals(0, service.photosCalls);
    }

    @Test public void keylessDetailUsesVerifiedLandscapeAndPreservesCandidatePosterAndGallery() {
        FakeService service = artworkService();
        service.photosBody = landscapeBody();
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        Identity identity = provider.search(RESOURCE, new Query("今天是太阳雨", 2025, MediaType.MOVIE, "")).get(0).identity();
        DetailMetadata detail = provider.detail(RESOURCE, identity, "");
        assertNotNull(detail);
        assertEquals("https://img.example/poster.jpg", detail.poster());
        assertEquals("", detail.backdrop());
        assertEquals(0, service.photosCalls);
        assertEquals(LANDSCAPE, provider.backdrop(RESOURCE, identity, ""));
        assertEquals(List.of(LANDSCAPE), provider.photos(RESOURCE, identity, ""));
        assertEquals("36689621", service.photosId);
        assertEquals(false, service.photosTv);
    }

    @Test public void backdropRequiresPositiveLandscapeDimensionsOnTheChosenImageVariant() {
        FakeService service = artworkService();
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "36689621");
        for (String dimensions : List.of("width:600,height:900", "width:600,height:600", "width:1600",
                "height:900", "width:1600,height:0", "width:-1600,height:900", "width:1600,height:-1",
                "width:'NaN',height:900", "width:1600,height:{}", "width:1600.5,height:900")) {
            service.photosBody = "{photos:[{image:{large:{url:'" + LANDSCAPE + "'," + dimensions + "}}}]}";
            assertEquals(dimensions, "", provider.backdrop(RESOURCE, identity, ""));
            assertEquals(dimensions, List.of(LANDSCAPE), provider.photos(RESOURCE, identity, ""));
        }
        service.photosBody = "{photos:[{image:{large:{url:'" + LANDSCAPE + "',width:600,height:900},"
                + "normal:{url:'https://img.example/normal.jpg',width:800,height:450}}}]}";
        assertEquals("https://img.example/normal.jpg", provider.backdrop(RESOURCE, identity, ""));
    }

    @Test public void backdropSkipsPortraitUnknownAndInvalidUrlsWithoutGuessingFromUrl() {
        FakeService service = artworkService();
        service.photosBody = "{photos:[{image:{large:{url:'https://img.example/1920x1080.jpg'}}},"
                + "{image:{large:{url:'https://img.example/portrait.jpg',width:600,height:900}}},"
                + "{image:{large:{url:'javascript:bad.jpg',width:1600,height:900}}},"
                + "{image:{large:{url:'https://img.example/page',width:1600,height:900}}},"
                + "{image:{large:{url:'" + LANDSCAPE + "',width:1600,height:1200}}}]}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "36689621");
        assertEquals(LANDSCAPE, provider.backdrop(RESOURCE, identity, ""));
        assertEquals(List.of("https://img.example/1920x1080.jpg", "https://img.example/portrait.jpg", LANDSCAPE),
                provider.photos(RESOURCE, identity, ""));
    }

    @Test public void photoFailuresAndSubjectMismatchKeepPosterFallbackAndAllowRetry() {
        FakeService service = artworkService();
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        Identity identity = provider.search(RESOURCE, new Query("今天是太阳雨", 2025, MediaType.MOVIE, "")).get(0).identity();
        String photo = "photos:[{image:{large:{url:'" + LANDSCAPE + "',width:1600,height:1200}}}]";
        for (String body : List.of("", "[]", "{broken", "{photos:{}}", "{photos:[]}",
                "{challenge:true," + photo + "}", "{subject_id:'123'," + photo + "}",
                "{subject:{id:'123'}," + photo + "}", "{code:403," + photo + "}",
                landscapeBody().replace("tv/36689621", "tv/123"))) {
            service.photosBody = body;
            DetailMetadata detail = provider.detail(RESOURCE, identity, "");
            assertEquals(body, "https://img.example/poster.jpg", detail.poster());
            assertEquals(body, "", detail.backdrop());
            assertEquals(body, "", provider.backdrop(RESOURCE, identity, ""));
            assertTrue(body, provider.photos(RESOURCE, identity, "").isEmpty());
        }
        service.abstractBody = "";
        service.photosBody = landscapeBody();
        assertEquals("https://img.example/poster.jpg", provider.detail(RESOURCE, identity, "").poster());
        assertEquals(LANDSCAPE, provider.backdrop(RESOURCE, identity, ""));
        service.abstractBody = "{subject:{id:'123',title:'Other title'}}";
        int calls = service.photosCalls;
        assertNull(provider.detail(RESOURCE, identity, ""));
        assertEquals(calls, service.photosCalls);
    }

    @Test public void photoTransportFailureCannotLoseUsableDetail() {
        FakeService service = new FakeService() {
            @Override public String loadDoubanMetadataPhotos(String id, boolean tv) {
                throw new IllegalStateException("offline");
            }
        };
        service.abstractBody = "{id:'36689621',title:'Film',pic:{large:'https://img.example/poster.jpg'}}";
        DetailMetadata detail = new DoubanMetadataProvider(service).detail(RESOURCE,
                new Identity(Source.DOUBAN, MediaType.MOVIE, "36689621"), "");
        assertEquals("https://img.example/poster.jpg", detail.poster());
        assertEquals("", detail.backdrop());
        assertEquals("", new DoubanMetadataProvider(service).backdrop(RESOURCE,
                new Identity(Source.DOUBAN, MediaType.MOVIE, "36689621"), ""));
    }

    private static class ArtworkGateway extends PersonalRecommendationService {
        final Map<java.io.File, String> cache = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        String body = landscapeBody();
        ArtworkGateway() { super(null, new com.fongmi.android.tv.bean.TmdbConfig()); }
        @Override protected java.io.File doubanCacheDirectory() { return new java.io.File("test-artwork-cache"); }
        @Override protected String readDoubanCache(java.io.File file, long ttl) { return cache.get(file); }
        @Override protected void writeDoubanCache(java.io.File file, String body) { cache.put(file, body); }
        @Override public String loadDoubanMetadataCandidateSnapshot(String id) { return ""; }
        @Override public String loadDoubanMetadataAbstract(String id) {
            return "{id:'36689621',title:'Film',pic:{large:'https://img.example/poster.jpg'}}";
        }
        @Override protected okhttp3.Response executeDoubanRequest(okhttp3.Request request) {
            calls.incrementAndGet();
            assertEquals("https://m.douban.com/rexxar/api/v2/movie/36689621/photos?start=0&count=24", request.url().toString());
            return new okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("fixture").body(okhttp3.ResponseBody.create(body, okhttp3.MediaType.get("application/json"))).build();
        }
    }

    private static void resetArtworkRequestState() throws Exception {
        for (String name : List.of("doubanRequestBlockedUntil", "doubanLastRequestAt")) {
            java.lang.reflect.Field field = PersonalRecommendationService.class.getDeclaredField(name);
            field.setAccessible(true); field.setLong(null, 0);
        }
        java.lang.reflect.Field field = PersonalRecommendationService.class.getDeclaredField("doubanCooldownLoaded");
        field.setAccessible(true); field.setBoolean(null, true);
    }

    @Test public void concurrentBackdropAndGalleryReuseOnePhotoNetworkFetch() throws Exception {
        resetArtworkRequestState();
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            ArtworkGateway gateway = new ArtworkGateway();
            DoubanMetadataProvider provider = new DoubanMetadataProvider(gateway);
            Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "36689621");
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Future<String> backdrop = executor.submit(() -> { start.await(); return provider.backdrop(RESOURCE, identity, ""); });
            java.util.concurrent.Future<List<String>> gallery = executor.submit(() -> { start.await(); return provider.photos(RESOURCE, identity, ""); });
            start.countDown();
            assertEquals(LANDSCAPE, backdrop.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(List.of(LANDSCAPE), gallery.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(LANDSCAPE, provider.backdrop(RESOURCE, identity, ""));
            assertEquals(List.of(LANDSCAPE), provider.photos(RESOURCE, identity, ""));
            assertEquals(1, gateway.calls.get());
        } finally { executor.shutdownNow(); resetArtworkRequestState(); }
    }

    @Test public void failedPhotoFetchDoesNotStickInExistingCache() throws Exception {
        resetArtworkRequestState();
        try {
            ArtworkGateway gateway = new ArtworkGateway(); gateway.body = "{photos:[]}";
            DoubanMetadataProvider provider = new DoubanMetadataProvider(gateway);
            Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "36689621");
            assertEquals("", provider.backdrop(RESOURCE, identity, ""));
            assertTrue(gateway.cache.isEmpty());
            gateway.body = landscapeBody();
            assertEquals(LANDSCAPE, provider.backdrop(RESOURCE, identity, ""));
            assertEquals(List.of(LANDSCAPE), provider.photos(RESOURCE, identity, ""));
            assertEquals(2, gateway.calls.get());
        } finally { resetArtworkRequestState(); }
    }

    @Test public void photosUsesKnownKindAndActualImageUrlsWithoutGuessing() throws Exception {
        FakeService service = new FakeService();
        service.photosBody = "{'subject':{'id':'123'},'photos':["
                + "{'id':'99999','image':{'large':{'url':'https://img.example/a.jpg'}}},"
                + "{'image':{'large':{'url':'javascript:alert(1)'},'normal':{'url':'https://img.example/b.webp'}}},"
                + "{'image':{'large':{'url':'https://img.example/a.jpg'}}},"
                + "{'image':{'large':{'url':'https://m.douban.com/movie/subject/123/'}}}]}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        assertEquals(List.of("https://img.example/a.jpg", "https://img.example/b.webp"),
                provider.photos(RESOURCE, new Identity(Source.DOUBAN, MediaType.TV, "123"), "zh-CN"));
        assertEquals("123", service.photosId);
        assertTrue(service.photosTv);
        for (Identity identity : List.of(new Identity(Source.DOUBAN, MediaType.UNKNOWN, "123"),
                new Identity(Source.TMDB, MediaType.MOVIE, "123"))) {
            assertTrue(provider.photos(RESOURCE, identity, "zh-CN").isEmpty());
        }
        assertTrue(provider.photos(null, new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "").isEmpty());
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> new Identity(Source.DOUBAN, MediaType.MOVIE, "0"));
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> new Identity(Source.DOUBAN, MediaType.MOVIE, "../123"));
        assertEquals(1, service.photosCalls);
        assertEquals(0, service.suggestCalls);
    }

    @Test public void photosRejectErrorsChallengesAndBadSubjectEchoWithoutNegativeCaching() throws Exception {
        FakeService service = new FakeService();
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "123");
        String photo = "'photos':[{'id':'555','image':{'large':{'url':'https://img.example/a.jpg'}}}]";
        for (String prefix : List.of("'r':1,", "'code':403,", "'r':0.5,", "'subject':{'id':'456'},",
                "'subject':{'id':{}},", "'subject_id':null,", "'msg':'captcha required',", "'message':'验证访问',")) {
            service.photosBody = "{" + prefix + photo + "}";
            assertTrue(service.photosBody, provider.photos(RESOURCE, identity, "").isEmpty());
        }
        for (String bad : List.of("<html>captcha</html>", "[]", "{broken", "{'photos':{}}")) {
            service.photosBody = bad;
            assertTrue(provider.photos(RESOURCE, identity, "").isEmpty());
        }
        service.photosBody = "{" + photo + "}";
        assertEquals(List.of("https://img.example/a.jpg"), provider.photos(RESOURCE, identity, ""));
    }

    @Test public void photosCapsOrderedUniqueImagesAt24() throws Exception {
        FakeService service = new FakeService();
        StringBuilder body = new StringBuilder("{'photos':[null,42");
        for (int i = 0; i < 30; i++) body.append(",{'image':{'normal':{'url':'https://img.example/").append(i).append(".jpg'}}}");
        service.photosBody = body.append("]}").toString();
        List<String> photos = new DoubanMetadataProvider(service).photos(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "");
        assertEquals(24, photos.size());
        assertEquals("https://img.example/0.jpg", photos.get(0));
        assertEquals("https://img.example/23.jpg", photos.get(23));
    }

    @Test public void photos403UsesExistingCooldownWithoutChangingOtherEndpoints() throws Exception {
        java.lang.reflect.Method method = PersonalRecommendationService.class.getDeclaredMethod("shouldCoolDownDoubanRequests", String.class, int.class);
        method.setAccessible(true);
        assertEquals(true, method.invoke(null, "photos", 403));
        assertEquals(false, method.invoke(null, "related", 403));
        assertEquals(true, method.invoke(null, "related", 429));
        assertEquals(false, method.invoke(null, "photos", 404));
    }

    @Test public void parsesVerifiedSuggestionCandidatesAndRejectsInvalidIds() {
        String fixture = "[{\"id\":\"1291843\",\"title\":\"The Matrix\",\"type\":\"movie\",\"year\":\"1999\",\"img\":\"https://img.example/poster.jpg\"},{\"id\":\"0\",\"title\":\"Invalid\"},{\"id\":\"x\",\"title\":\"Bad\"}]";
        List<Candidate> candidates = DoubanMetadataProvider.parseCandidates(fixture);
        assertEquals(1, candidates.size());
        assertEquals(new Identity(Source.DOUBAN, MediaType.MOVIE, "1291843"), candidates.get(0).identity());
        assertEquals("The Matrix", candidates.get(0).title());
        assertEquals(1999, candidates.get(0).year());
        assertEquals("https://img.example/poster.jpg", candidates.get(0).poster());
    }

    @Test public void mapsStructuredAbstractAndPreservesCandidateIfAbstractIsSparse() {
        Candidate candidate = new Candidate(new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "想见你", 2019, "https://img.example/poster.jpg");
        DetailMetadata metadata = DoubanMetadataProvider.parseDetail("{\"r\":0,\"subject\":{\"id\":\"30468961\",\"title\":\"想见你\",\"is_tv\":true,\"release_year\":\"2019\",\"rate\":\"9.3\"}}", candidate);
        assertEquals("想见你", metadata.title());
        assertEquals(2019, metadata.year());
        assertEquals("https://img.example/poster.jpg", metadata.poster());
        assertEquals(DetailMetadata.RatingSource.DOUBAN, metadata.rating().source());
        assertEquals(9.3, metadata.rating().value(), 0.01);
        DetailMetadata rejected = DoubanMetadataProvider.parseDetail("{\"code\":403,\"msg\":\"forbidden\"}", candidate);
        assertEquals("想见你", rejected.title());
        assertEquals("https://img.example/poster.jpg", rejected.poster());
    }

    @Test public void emptyOrMismatchedAbstractReturnsNoMetadata() {
        assertNull(DoubanMetadataProvider.parseDetail("", null));
        Candidate candidate = new Candidate(new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "Film", 2020, "poster");
        assertNull(DoubanMetadataProvider.parseDetail("{\"subject\":{\"id\":\"456\",\"title\":\"Wrong\"}}", candidate));
        assertTrue(DoubanMetadataProvider.parseCandidates("not json").isEmpty());
    }

    @Test public void providerDetailFillsSparseAbstractFromSearchedCandidate() {
        FakeService service = new FakeService();
        service.suggestBody = "[{\"id\":\"30468961\",\"title\":\"想见你\",\"type\":\"tv\",\"year\":\"2019\",\"img\":\"https://img.example/poster.jpg\"}]";
        service.abstractBody = "{\"r\":0,\"subject\":{\"id\":\"30468961\",\"rate\":\"9.3\"}}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);

        List<Candidate> candidates = provider.search(RESOURCE, new Query("想见你", 2019, MediaType.TV, "zh-CN"));
        assertEquals(1, candidates.size());

        DetailMetadata detail = provider.detail(RESOURCE, candidates.get(0).identity(), "zh-CN");
        assertNotNull(detail);
        assertEquals("想见你", detail.title());
        assertEquals(2019, detail.year());
        assertEquals("https://img.example/poster.jpg", detail.poster());
        assertNotNull(detail.rating());
        assertEquals(9.3, detail.rating().value(), 0.01);
    }

    @Test public void providerDetailRejectsMismatchedEchoedIdWithAndWithoutCandidate() {
        FakeService service = new FakeService();
        service.suggestBody = "[{\"id\":\"123\",\"title\":\"Film A\",\"type\":\"movie\",\"year\":\"2020\",\"img\":\"https://img.example/a.jpg\"}]";
        service.abstractBody = "{\"r\":0,\"subject\":{\"id\":\"456\",\"title\":\"Film B\",\"rate\":\"8.5\"}}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);

        assertNull(provider.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "zh-CN"));

        provider.search(RESOURCE, new Query("Film A", 2020, MediaType.MOVIE, "zh-CN"));
        assertNull(provider.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "123"), "zh-CN"));
    }

    @Test public void providerDetailRejectsNonzeroRStatus() {
        FakeService service = new FakeService();
        service.abstractBody = "{\"r\":1,\"subject\":{\"id\":\"30468961\",\"title\":\"Should Be Ignored\",\"rate\":\"1.0\"}}";
        DoubanMetadataProvider provider = new DoubanMetadataProvider(service);
        assertNull(provider.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "zh-CN"));

        Candidate candidate = new Candidate(new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "想见你", 2019, "https://img.example/poster.jpg");
        DetailMetadata fallback = DoubanMetadataProvider.parseDetail(service.abstractBody, candidate);
        assertNotNull(fallback);
        assertEquals("想见你", fallback.title());
        assertNull(fallback.rating());
    }

    @Test public void providerDetailUsesPersistedSnapshotAcrossRestartWithoutExtraSearch() {
        FakeService service = new FakeService();
        service.suggestBody = "[{\"id\":\"30468961\",\"title\":\"想见你\",\"type\":\"tv\",\"year\":\"2019\",\"img\":\"https://img.example/poster.jpg\"}]";
        DoubanMetadataProvider firstSession = new DoubanMetadataProvider(service);
        firstSession.search(RESOURCE, new Query("想见你", 2019, MediaType.TV, "zh-CN"));
        assertEquals(1, service.suggestCalls);

        service.abstractBody = "{\"r\":0,\"subject\":{\"id\":\"30468961\",\"rate\":\"9.3\"}}";
        DoubanMetadataProvider restartedSession = new DoubanMetadataProvider(service);
        DetailMetadata detail = restartedSession.detail(RESOURCE, new Identity(Source.DOUBAN, MediaType.TV, "30468961"), "zh-CN");
        assertEquals(1, service.suggestCalls);
        assertNotNull(detail);
        assertEquals("想见你", detail.title());
        assertEquals(2019, detail.year());
        assertEquals("https://img.example/poster.jpg", detail.poster());
        assertEquals(9.3, detail.rating().value(), 0.01);
    }
}
