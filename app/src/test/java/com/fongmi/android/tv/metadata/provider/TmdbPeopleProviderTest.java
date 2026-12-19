package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
import com.fongmi.android.tv.service.TmdbService;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class TmdbPeopleProviderTest {
    private static final Resource RESOURCE = new Resource("cfg", "site", "vod");
    private static final Identity MOVIE = new Identity(Source.TMDB, MediaType.MOVIE, "550");
    private static final Ref PERSON = new Ref(Source.TMDB, "287", EntityKind.PERSON);
    private static final TmdbConfig CONFIG = TmdbConfig.objectFrom("{'apiKey':'fixture','apiAuto':false,'imageBase':'https://cdn.example'}");
    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private static class Fixture extends TmdbService {
        JsonObject body = json("{'id':550,'cast':[],'crew':[]}");
        int calls;
        String type, id, loader;
        Exception error;
        Runnable after = () -> {};
        private JsonObject response() throws Exception {
            calls++; after.run(); if (error != null) throw error; return body;
        }
        public JsonObject peopleSearch(String query, TmdbConfig config) throws Exception { return response(); }
        public JsonObject peopleCredits(String id, String type, TmdbConfig config, String language) throws Exception {
            this.id = id; this.type = type; loader = "credits"; return response();
        }
        public JsonObject peoplePerson(String id, TmdbConfig config, String language) throws Exception {
            this.id = id; loader = "person"; return response();
        }
        public JsonObject peoplePersonPhotos(String id, TmdbConfig config, String language) throws Exception {
            this.id = id; loader = "photos"; return response();
        }
        public JsonObject peoplePersonWorks(String id, TmdbConfig config, String language) throws Exception {
            this.id = id; loader = "works"; return response();
        }
    }
    private TmdbMetadataProvider provider(Fixture f) { return new TmdbMetadataProvider(f, () -> CONFIG, (c,s,v) -> true); }
    private static String personBody(String section) { return "{'id':287,'name':'<b>Brad</b>','biography':'<p>Hello</p><script>evil</script><p>World</p>','birthday':'1963-12-18','profile_path':'/brad.jpg'," + section + "}"; }

    @Test public void movieCreditsPreserveNativePersonIdAndRole() throws Exception {
        Fixture f = new Fixture(); f.body = json("{'id':550,'cast':[{'id':287,'name':'<b>Brad</b>','character':'Tyler','profile_path':'/brad.jpg'}],'crew':[{'id':7467,'name':'David','job':'Director'}]}");
        List<Credit> credits = provider(f).people(RESOURCE, MOVIE, "zh-CN");
        assertEquals(2, credits.size()); assertEquals(PERSON, credits.get(0).ref());
        assertEquals("Brad", credits.get(0).name()); assertEquals("Tyler", credits.get(0).role());
        assertEquals("https://cdn.example/t/p/w342/brad.jpg", credits.get(0).portrait());
        assertEquals("Director", credits.get(1).role()); assertEquals("movie", f.type);
    }
    @Test public void tvAggregateCreditsKeepAllCharactersAndJobs() throws Exception {
        Fixture f = new Fixture(); f.body = json("{'id':1399,'cast':[{'id':287,'name':'Brad','roles':[{'character':'One'},{'character':'Two'}]}],'crew':[{'id':1,'name':'Crew','jobs':[{'job':'Director'},{'job':'Writer'}]}]}");
        List<Credit> credits = provider(f).people(RESOURCE, new Identity(Source.TMDB, MediaType.TV, "1399"), "en");
        assertEquals("One / Two", credits.get(0).role()); assertEquals("Director / Writer", credits.get(1).role());
        assertEquals("tv", f.type);
        assertEquals(CreditKind.CAST, credits.get(0).creditKind());
        assertEquals(CreditKind.CREW, credits.get(1).creditKind());
    }
    @Test public void creditKindsFollowSourceArraysRatherThanDisplayRoles() throws Exception {
        Fixture f = new Fixture(); f.body = json("{'id':550,'cast':[{'id':287,'name':'Actor','character':'The Director'}],'crew':[{'id':287,'name':'Actor','job':'Sound'},{'id':2,'name':'Costumer','job':'Costume Design'},{'id':3,'name':'Stunt','job':'Stunts'}]}");
        List<Credit> credits = provider(f).people(RESOURCE, MOVIE, "en");
        assertEquals(4, credits.size());
        assertEquals("The Director", credits.get(0).role());
        assertEquals(CreditKind.CAST, credits.get(0).creditKind());
        assertEquals(credits.get(0).ref(), credits.get(1).ref());
        assertEquals(List.of("Sound", "Costume Design", "Stunts"), credits.subList(1, 4).stream().map(Credit::role).toList());
        assertTrue(credits.subList(1, 4).stream().allMatch(c -> c.creditKind() == CreditKind.CREW));
    }
    @Test public void profileKeepsIdentitySanitizesBiographyAndDoesNotLoadSections() throws Exception {
        Fixture f = new Fixture(); f.body = json(personBody("'combined_credits':false,'images':{'error':'broken'}"));
        Person p = provider(f).person(RESOURCE, PERSON, "zh-CN");
        assertEquals(PERSON, p.ref()); assertEquals("Brad", p.name()); assertEquals("Hello" + (char)10 + "World", p.biography());
        assertTrue(p.attributes().stream().anyMatch(a -> a.value().equals("1963-12-18"))); assertEquals(1, f.calls); assertEquals("person", f.loader);
    }
    @Test public void photosAreSafeDeduplicatedAndComplete() throws Exception {
        Fixture f = new Fixture(); f.body = json("{'id':287,'profiles':[{'file_path':'/brad.jpg'},{'file_path':'/brad.jpg'},{'file_path':'javascript:bad.jpg'},{'file_path':'//evil.test/a.jpg'},{'file_path':'https://u:p@evil.test/a.jpg'},{'file_path':'/../bad.jpg'}]}");
        Photos photos = provider(f).personPhotos(RESOURCE, PERSON, "en");
        assertEquals(List.of("https://cdn.example/t/p/w780/brad.jpg"), photos.items()); assertTrue(photos.complete()); assertEquals("photos", f.loader);
    }
    @Test public void worksKeepRealIdsTypesTitlesAndAllUnpaginatedRows() throws Exception {
        Fixture f = new Fixture(); StringBuilder works = new StringBuilder();
        for (int i = 1; i <= 65; i++) { if (i > 1) works.append(','); works.append("{'id':" + i + ",'media_type':'movie','title':'Film " + i + "','original_title':'Original','release_date':'2001-01-01','character':'Role'}"); }
        f.body = json("{'id':287,'cast':[" + works + "],'crew':[{'id':1,'media_type':'tv','name':'Series','first_air_date':'2020-01-01','job':'Director'}]}");
        Works result = provider(f).personWorks(RESOURCE, PERSON, "en");
        assertEquals(66, result.items().size()); assertTrue(result.complete()); assertEquals("works", f.loader);
        Work first = result.items().get(0); assertEquals("1", first.id()); assertEquals("movie", first.nativeType()); assertEquals("Original", first.originalTitle()); assertEquals(2001, first.year());
        assertEquals("tv", result.items().get(65).nativeType()); assertEquals(Source.TMDB, first.source());
    }
    @Test public void emptyArraysAreEmptySuccessNotMissingPayload() throws Exception {
        Fixture f = new Fixture(); assertTrue(provider(f).people(RESOURCE, MOVIE, "en").isEmpty());
        f.body = json("{'id':287,'profiles':[],'combined_credits':false}");
        assertTrue(provider(f).personPhotos(RESOURCE, PERSON, "en").items().isEmpty());
        f.body = json("{'id':287,'cast':[],'crew':[],'images':false}");
        assertTrue(provider(f).personWorks(RESOURCE, PERSON, "en").items().isEmpty());
    }
    @Test public void credentialsSitePolicyAndCancelledCallsPerformNoTransport() throws Exception {
        Fixture f = new Fixture(); TmdbMetadataProvider noCredentials = new TmdbMetadataProvider(f, TmdbConfig::new, (c,s,v) -> true);
        assertNull(noCredentials.people(RESOURCE, MOVIE, "en"));
        TmdbMetadataProvider denied = new TmdbMetadataProvider(f, () -> CONFIG, (c,s,v) -> false);
        assertNull(denied.person(RESOURCE, PERSON, "en")); assertNull(denied.personPhotos(RESOURCE, PERSON, "en")); assertNull(denied.personWorks(RESOURCE, PERSON, "en"));
        Thread.currentThread().interrupt(); try { assertNull(provider(f).people(RESOURCE, MOVIE, "en")); } finally { Thread.interrupted(); }
        assertEquals(0, f.calls);
    }
    @Test public void rejectedIdentityAndKindCannotRequestAnotherEntity() {
        Fixture f = new Fixture(); TmdbMetadataProvider p = provider(f);
        assertThrows(IllegalArgumentException.class, () -> p.people(RESOURCE, new Identity(Source.TMDB, MediaType.MOVIE, "0"), "en"));
        assertThrows(IllegalArgumentException.class, () -> p.person(RESOURCE, new Ref(Source.DOUBAN, "287", EntityKind.PERSON), "en"));
        assertThrows(IllegalArgumentException.class, () -> p.person(RESOURCE, new Ref(Source.TMDB, "287", EntityKind.COMPANY), "en"));
        assertEquals(0, f.calls);
    }
    @Test public void wrongIdsChallengeNullAndMalformedArraysRemainErrors() {
        Fixture f = new Fixture(); TmdbMetadataProvider p = provider(f);
        for (String value : List.of("{'id':551,'cast':[],'crew':[]}", "{'id':550,'cast':{},'crew':[]}", "{'id':550,'cast':[{'id':0,'name':'Invalid'}],'crew':[]}", "{'id':550,'cast':[null],'crew':[]}", "{'success':false,'status_message':'blocked'}")) {
            f.body = json(value); assertThrows(Exception.class, () -> p.people(RESOURCE, MOVIE, "en"));
        }
        f.body = null; assertThrows(Exception.class, () -> p.people(RESOURCE, MOVIE, "en"));
        f.body = json("{'id':288,'profiles':[]}"); assertThrows(Exception.class, () -> p.personPhotos(RESOURCE, PERSON, "en"));
        f.body = json("{'id':287,'profiles':{}}"); assertThrows(Exception.class, () -> p.personPhotos(RESOURCE, PERSON, "en"));
        f.body = json("{'id':287,'cast':[{'id':1,'media_type':'person','name':'Not work'}],'crew':[]}"); assertThrows(Exception.class, () -> p.personWorks(RESOURCE, PERSON, "en"));
    }
    @Test public void cancellationAndChangedPermissionDiscardResponseButErrorsPropagate() throws Exception {
        Fixture f = new Fixture(); f.error = new CancellationException(); assertNull(provider(f).people(RESOURCE, MOVIE, "en"));
        f.error = new IOException("transport failure"); assertThrows(IOException.class, () -> provider(f).people(RESOURCE, MOVIE, "en"));
        f.error = null; AtomicBoolean allowed = new AtomicBoolean(true); f.after = () -> allowed.set(false);
        assertNull(new TmdbMetadataProvider(f, () -> CONFIG, (c,s,v) -> allowed.get()).people(RESOURCE, MOVIE, "en"));
    }
    @Test public void interruptedTransportExceptionCannotBecomeAnAcceptedError() throws Exception {
        Fixture f = new Fixture(); f.error = new java.io.InterruptedIOException("cancelled"); f.after = () -> Thread.currentThread().interrupt();
        try { assertNull(provider(f).people(RESOURCE, MOVIE, "en")); } finally { Thread.interrupted(); }
    }
    @Test public void credentialSwitchDiscardsAllCompletedPeoplePayloads() throws Exception {
        Fixture f = new Fixture(); java.util.concurrent.atomic.AtomicReference<TmdbConfig> config = new java.util.concurrent.atomic.AtomicReference<>(CONFIG);
        f.after = () -> config.set(TmdbConfig.objectFrom("{'apiKey':'changed','apiAuto':false}"));
        assertNull(new TmdbMetadataProvider(f, config::get, (c,s,v) -> true).people(RESOURCE, MOVIE, "en"));
        assertEquals(1, f.calls);
    }
    @Test public void unknownPersonKindIsInferredFromPersonSchemaAndPhotosDoNotTruncate() throws Exception {
        Fixture f = new Fixture(); StringBuilder photos = new StringBuilder();
        for (int i = 0; i < 70; i++) { if (i > 0) photos.append(','); photos.append("{'file_path':'/" + i + ".jpg'}"); }
        f.body = json("{'id':287,'profiles':[" + photos + "]}");
        TmdbMetadataProvider p = provider(f);
        JsonObject photoPayload = f.body;
        f.body = json(personBody("'images':false"));
        assertEquals(EntityKind.PERSON, p.person(RESOURCE, new Ref(Source.TMDB, "287", EntityKind.UNKNOWN), "en").ref().kind());
        f.body = photoPayload;
        assertEquals(70, p.personPhotos(RESOURCE, PERSON, "en").items().size());
    }
    @Test public void encodedTraversalAndAuthorityImagesCannotBeRewrittenAsTrustedPaths() throws Exception {
        Fixture f = new Fixture(); f.body = json("{'id':287,'profiles':[{'file_path':'/%2e%2e/evil.jpg'},{'file_path':'/%2F%2Fevil.test/a.jpg'},{'file_path':'/valid.jpg'}]}");
        assertEquals(List.of("https://cdn.example/t/p/w780/valid.jpg"), provider(f).personPhotos(RESOURCE, PERSON, "en").items());
    }
    @Test public void realStrictServiceKeepsLazySectionsAndFailuresIndependent() throws Exception {
        List<String> paths = new java.util.ArrayList<>();
        AtomicBoolean failImages = new AtomicBoolean(true);
        TmdbService transport = new TmdbService() {
            @Override protected okhttp3.Response executePeople(String url, TmdbConfig config) {
                okhttp3.HttpUrl parsed = okhttp3.HttpUrl.get(url);
                assertNull(parsed.queryParameter("append_to_response"));
                String path = parsed.encodedPath(); paths.add(path);
                String body;
                if (path.endsWith("/images")) body = failImages.get() ? "{'id':287,'profiles':{}}" : "{'id':287,'profiles':[]}";
                else if (path.endsWith("/combined_credits")) body = "{'id':287,'cast':[],'crew':[],'images':false}";
                else body = "{'id':287,'name':'Brad','biography':'Biography','images':false,'combined_credits':false}";
                return new okhttp3.Response.Builder().request(new okhttp3.Request.Builder().url(url).build())
                        .protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("fixture")
                        .body(okhttp3.ResponseBody.create(body, okhttp3.MediaType.get("application/json"))).build();
            }
        };
        TmdbMetadataProvider p = new TmdbMetadataProvider(transport, () -> CONFIG, (c,s,v) -> true);
        assertEquals("Biography", p.person(RESOURCE, PERSON, "en").biography());
        assertEquals(List.of("/3/person/287"), paths);
        assertThrows(IllegalStateException.class, () -> p.personPhotos(RESOURCE, PERSON, "en"));
        Works works = p.personWorks(RESOURCE, PERSON, "en");
        assertTrue(works.items().isEmpty()); assertTrue(works.complete());
        assertEquals("Brad", p.person(RESOURCE, PERSON, "en").name());
        failImages.set(false);
        Photos photos = p.personPhotos(RESOURCE, PERSON, "en");
        assertTrue(photos.items().isEmpty()); assertTrue(photos.complete());
        assertEquals(List.of("/3/person/287", "/3/person/287/images", "/3/person/287/combined_credits", "/3/person/287", "/3/person/287/images"), paths);
    }
    @Test public void peopleSubjectSearchIsUncachedAndExcludesPersonResults() throws Exception {
        Fixture f = new Fixture(); f.body = json("{'results':[{'id':550,'media_type':'movie','title':'Film','release_date':'1999-01-01'},{'id':287,'media_type':'person','name':'Brad'}]}");
        TmdbMetadataProvider p = provider(f); Query query = new Query("Film", 1999, MediaType.MOVIE, "en");
        assertEquals("550", p.searchPeople(RESOURCE, query).get(0).identity().id());
        f.body = json("{'results':[]}"); assertTrue(p.searchPeople(RESOURCE, query).isEmpty()); assertEquals(2, f.calls);
        f.error = new IOException(); assertThrows(IOException.class, () -> p.searchPeople(RESOURCE, query));
    }
}
