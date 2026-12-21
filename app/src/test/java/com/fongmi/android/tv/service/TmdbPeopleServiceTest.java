package com.fongmi.android.tv.service;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.google.gson.JsonObject;
import org.junit.After;
import org.junit.Test;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.CancellationException;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import static org.junit.Assert.*;

public class TmdbPeopleServiceTest {
    private static final TmdbConfig CONFIG = TmdbConfig.objectFrom("{'apiBase':'https://api.example/3','apiAuto':false,'apiKey':'fixture'}");
    private static class Fixture extends TmdbService {
        String body = "{'id':550,'cast':[],'crew':[]}";
        String url;
        int code = 200, calls;
        boolean interrupt;
        protected Response executePeople(String url, TmdbConfig config) {
            this.url = url; calls++; if (interrupt) Thread.currentThread().interrupt();
            return new Response.Builder().request(new Request.Builder().url(url).build()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                    .body(ResponseBody.create(body, MediaType.get("application/json"))).build();
        }
    }
    private JsonObject call(Fixture service, String name, Object... arguments) throws Exception {
        Class<?>[] types = new Class<?>[arguments.length];
        for (int i = 0; i < arguments.length; i++) types[i] = arguments[i] instanceof TmdbConfig ? TmdbConfig.class : String.class;
        try { return (JsonObject) TmdbService.class.getMethod(name, types).invoke(service, arguments); }
        catch (NoSuchMethodException e) { throw new AssertionError("Missing strict people facade " + name, e); }
        catch (InvocationTargetException e) { if (e.getCause() instanceof Exception failure) throw failure; throw e; }
    }
    private JsonObject credits(Fixture f, String id, String type) throws Exception { return call(f, "peopleCredits", id, type, CONFIG, "zh-CN"); }
    private JsonObject person(Fixture f, String id) throws Exception { return call(f, "peoplePerson", id, CONFIG, "en-US"); }
    @After public void clearInterruptAndCircuit() { Thread.interrupted(); TmdbService.clearAuthFailuresForTest(); }

    @Test public void movieAndAggregateTvEndpointsAreUncachedAndLanguageScoped() throws Exception {
        Fixture f = new Fixture(); assertEquals(550, credits(f, "550", "movie").get("id").getAsInt());
        HttpUrl movie = HttpUrl.get(f.url); assertEquals("/3/movie/550/credits", movie.encodedPath());
        assertEquals("fixture", movie.queryParameter("api_key")); assertEquals("zh-CN", movie.queryParameter("language"));
        credits(f, "550", "tv"); assertEquals("/3/tv/550/aggregate_credits", HttpUrl.get(f.url).encodedPath()); assertEquals(2, f.calls);
        credits(f, "550", "movie"); assertEquals(3, f.calls);
    }
    @Test public void biographyRequestsOnlyPersonAndIgnoresUnrequestedSections() throws Exception {
        Fixture f = new Fixture();
        for (String body : new String[]{"{'id':287,'name':'Brad'}", "{'id':287,'name':'Brad','images':false,'combined_credits':{'error':'broken'}}"}) {
            f.body = body; assertEquals("Brad", person(f, "287").get("name").getAsString());
            HttpUrl url = HttpUrl.get(f.url); assertEquals("/3/person/287", url.encodedPath());
            assertNull(url.queryParameter("append_to_response")); assertEquals("en-US", url.queryParameter("language"));
        }
        assertEquals(2, f.calls);
    }
    @Test public void photosRequestOnlyImagesAndAllowMissingOrBrokenOtherSections() throws Exception {
        Fixture f = new Fixture(); f.body = "{'id':287,'profiles':[],'combined_credits':false}";
        for (int i = 0; i < 2; i++) {
            assertEquals(0, call(f, "peoplePersonPhotos", "287", CONFIG, "en-US").getAsJsonArray("profiles").size());
            HttpUrl url = HttpUrl.get(f.url); assertEquals("/3/person/287/images", url.encodedPath());
            assertNull(url.queryParameter("append_to_response")); assertNull(url.queryParameter("page"));
        }
        assertEquals(2, f.calls);
    }
    @Test public void worksRequestOnlyCombinedCreditsAndAllowMissingOrBrokenOtherSections() throws Exception {
        Fixture f = new Fixture(); f.body = "{'id':287,'cast':[],'crew':[],'images':false}";
        for (int i = 0; i < 2; i++) {
            assertEquals(0, call(f, "peoplePersonWorks", "287", CONFIG, "en-US").getAsJsonArray("cast").size());
            HttpUrl url = HttpUrl.get(f.url); assertEquals("/3/person/287/combined_credits", url.encodedPath());
            assertNull(url.queryParameter("append_to_response")); assertNull(url.queryParameter("page"));
            assertEquals("en-US", url.queryParameter("language"));
        }
        assertEquals(2, f.calls);
    }
    @Test public void eachPersonSectionRejectsOnlyItsOwnMalformedOrMismatchedPayload() {
        Fixture f = new Fixture();
        for (String body : new String[]{"{'id':288,'profiles':[]}", "{'id':287,'profiles':{}}", "{'id':287}", "{'id':287,'profiles':[],'success':false}"}) {
            f.body = body; assertThrows(Exception.class, () -> call(f, "peoplePersonPhotos", "287", CONFIG, "en"));
        }
        for (String body : new String[]{"{'id':288,'cast':[],'crew':[]}", "{'id':287,'cast':{}}", "{'id':287,'cast':[]}", "{'id':287,'cast':[],'crew':[],'error':'broken'}"}) {
            f.body = body; assertThrows(Exception.class, () -> call(f, "peoplePersonWorks", "287", CONFIG, "en"));
        }
    }
    @Test public void searchBypassesLegacyCacheAndValidatesResultsArray() throws Exception {
        Fixture f = new Fixture(); f.body = "{'results':[]}";
        call(f, "peopleSearch", "Film", CONFIG); assertEquals("/3/search/multi", HttpUrl.get(f.url).encodedPath());
        assertEquals("Film", HttpUrl.get(f.url).queryParameter("query")); call(f, "peopleSearch", "Film", CONFIG); assertEquals(2, f.calls);
        f.body = "{'results':{}}"; assertThrows(Exception.class, () -> call(f, "peopleSearch", "Film", CONFIG));
    }
    @Test public void invalidRequestIdsTypesAndCredentialsNeverReachTransport() {
        Fixture f = new Fixture();
        for (String id : new String[]{"0", "-1", "287/credits", "1.0", "1000000000000000000", ""}) assertThrows(IllegalArgumentException.class, () -> credits(f, id, "movie"));
        assertThrows(IllegalArgumentException.class, () -> credits(f, "1", "person"));
        assertThrows(Exception.class, () -> call(f, "peopleSearch", "Film", new TmdbConfig())); assertEquals(0, f.calls);
    }
    @Test public void malformedIdentityErrorChallengeAndMissingArraysCannotBecomeEmptySuccess() {
        Fixture f = new Fixture();
        for (String body : new String[]{"null", "[]", "<html>challenge</html>", "{}", "{'id':551,'cast':[],'crew':[]}", "{'id':550,'cast':[],'crew':{}}", "{'id':550,'cast':[],'crew':[],'success':false}"}) {
            f.body = body; assertThrows(Exception.class, () -> credits(f, "550", "movie"));
        }
        f.body = "{'id':288,'name':'Brad'}";
        assertThrows(Exception.class, () -> person(f, "287"));
    }
    @Test public void invalidPersonNameAndRootErrorsAreRejected() {
        Fixture f = new Fixture();
        f.body = "{'id':287,'name':false,'images':{'profiles':[]},'combined_credits':{'cast':[],'crew':[]}}";
        assertThrows(Exception.class, () -> person(f, "287"));
        f.body = "{'id':287,'name':'Brad','success':false}";
        assertThrows(Exception.class, () -> person(f, "287"));
    }
    @Test public void httpErrorsStayErrorsAndUseExistingAuthCircuit() throws Exception {
        Fixture f = new Fixture(); f.code = 503; assertThrows(Exception.class, () -> credits(f, "550", "movie"));
        f.code = 401; assertThrows(TmdbService.AuthException.class, () -> credits(f, "550", "movie")); int count = f.calls;
        f.code = 200; assertThrows(TmdbService.AuthException.class, () -> credits(f, "550", "movie")); assertEquals(count, f.calls);
    }
    @Test public void interruptionBeforeOrAfterTransportCannotReturnAcceptedJson() {
        Fixture f = new Fixture(); Thread.currentThread().interrupt();
        try { assertThrows(CancellationException.class, () -> credits(f, "550", "movie")); assertEquals(0, f.calls); } finally { Thread.interrupted(); }
        f.interrupt = true; assertThrows(CancellationException.class, () -> credits(f, "550", "movie")); assertEquals(1, f.calls);
    }
}
