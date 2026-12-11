package com.fongmi.android.tv.service;

import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataPeople;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

public class WikidataServiceTest {
    private static final List<OkHttpClient> CLIENTS = new ArrayList<>();
    @org.junit.After public void closeClients() {
        for (OkHttpClient client : CLIENTS) client.dispatcher().executorService().shutdownNow();
        CLIENTS.clear();
    }

    private static final Identity MOVIE = new Identity(Source.TMDB, MediaType.MOVIE, "31");
    private static final MetadataPeople.Ref PERSON = new MetadataPeople.Ref(Source.TMDB, "31", MetadataPeople.EntityKind.PERSON);

    @Test public void exactMovieUsesNamespaceLimitTwoAndNeverWikipedia() throws Exception {
        Fixture f = new Fixture();
        f.mapping("P4947", "31", "Q11424", "tt0000031");
        WikidataService.Entity result = f.service.lookup(MOVIE, "zh-CN");
        assertNotNull(result);
        assertEquals("Q31", result.qid());
        assertEquals("tt0000031", result.imdbId());
        assertNull(result.article());
        assertEquals(2, f.requests.size());
        String query = f.requests.get(0).url().queryParameter("query");
        assertTrue(query.contains("wdt:P4947 \"31\""));
        assertTrue(query.contains("LIMIT 2"));
        assertTrue(f.requests.get(0).header("User-Agent").contains("WebHTV"));
    }

    @Test public void everyNativeNamespaceIsDistinct() throws Exception {
        Source[] sources = {Source.TMDB, Source.DOUBAN, Source.BANGUMI};
        String[] media = {"P4983", "P4529", "P5732"};
        String[] people = {"P4985", "P5284", "P6298"};
        for (int i = 0; i < sources.length; i++) {
            Fixture f = new Fixture();
            f.mapping(media[i], "31", "Q5398426", "tt31");
            assertNotNull(f.service.lookup(new Identity(sources[i], MediaType.TV, "31"), "en"));
            assertTrue(f.requests.get(0).url().queryParameter("query").contains(media[i]));
            f = new Fixture();
            f.mapping(people[i], "31", "Q5", "nm31");
            assertNotNull(f.service.lookup(new MetadataPeople.Ref(sources[i], "31", MetadataPeople.EntityKind.PERSON), "en"));
            assertTrue(f.requests.get(0).url().queryParameter("query").contains(people[i]));
        }
    }

    @Test public void duplicateQueryResultsAreRejectedBeforeEntityFetch() throws Exception {
        Fixture f = new Fixture();
        f.reply(bindings("Q31", "Q32"));
        assertNull(f.service.lookup(MOVIE, "en"));
        assertEquals(1, f.requests.size());
    }

    @Test public void wrongKindMissingClaimsAndMismatchedNativeIdAreRejected() throws Exception {
        for (String kind : new String[]{"Q5", "Q5398426", "Q999999"}) {
            Fixture f = new Fixture(); f.mapping("P4947", "31", kind, "tt31");
            assertNull(f.service.lookup(MOVIE, "en"));
        }
        Fixture f = new Fixture(); f.mapping("P4947", "32", "Q11424", "tt31");
        assertNull(f.service.lookup(MOVIE, "en"));
        f = new Fixture(); f.reply(bindings("Q31")); f.reply("{\"entities\":{\"Q31\":{\"id\":\"Q31\"}}}");
        assertNull(f.service.lookup(MOVIE, "en"));
    }

    @Test public void conflictingDeprecatedAndUnknownValueClaimsAreRejected() throws Exception {
        for (String property : new String[]{"P4947", "P31", "P345"}) {
            for (String fault : new String[]{"conflict", "deprecated", "novalue"}) {
                JsonObject entity = entity("P4947", "31", "Q11424", "tt31");
                JsonArray claims = entity.getAsJsonObject("claims").getAsJsonArray(property);
                if (fault.equals("conflict")) claims.add(claim(property.equals("P31") ? "Q5" : "999", property.equals("P31")));
                else if (fault.equals("deprecated")) claims.get(0).getAsJsonObject().addProperty("rank", "deprecated");
                else claims.get(0).getAsJsonObject().getAsJsonObject("mainsnak").addProperty("snaktype", "novalue");
                Fixture f = new Fixture(); f.reply(bindings("Q31")); f.reply(wrap(entity));
                assertNull(property + ":" + fault, f.service.lookup(MOVIE, "en"));
            }
        }
    }

    @Test public void personRequiresHumanAndPersonImdbPrefix() throws Exception {
        Fixture f = new Fixture(); f.mapping("P4985", "31", "Q43229", "nm31");
        assertNull(f.service.lookup(PERSON, "en"));
        f = new Fixture(); f.mapping("P4985", "31", "Q5", "tt31");
        assertNull(f.service.lookup(PERSON, "en"));
        f = new Fixture();
        assertNull(f.service.lookup(new MetadataPeople.Ref(Source.BANGUMI, "31", MetadataPeople.EntityKind.GROUP), "en"));
        assertNull(f.service.lookup(new Identity(Source.TMDB, MediaType.UNKNOWN, "31"), "en"));
        assertTrue(f.requests.isEmpty());
    }

    @Test public void descriptionIsNotBiographyAndDoesNotRequireImdb() throws Exception {
        Fixture f = new Fixture();
        JsonObject e = entity("P4985", "31", "Q5", "");
        describe(e, "en", "American actor");
        f.reply(bindings("Q31")); f.reply(wrap(e));
        WikidataService.Entity result = f.service.lookup(PERSON, "zh");
        assertNotNull(result);
        assertEquals("American actor", result.description());
        assertEquals("en", result.descriptionLanguage());
        assertNull(result.article());
        assertEquals(2, f.requests.size());
    }

    @Test public void englishFallbackUsesEnglishHostAndEncodedArticleAttribution() throws Exception {
        Fixture f = personWithArticle("en", "A & B/人物", "https://en.wikipedia.org/wiki/A_%26_B/人物");
        WikidataService.Article article = f.service.lookup(PERSON, "zh-Hans").article();
        assertNotNull(article);
        assertEquals("en", article.language());
        assertEquals("en.wikipedia.org", f.requests.get(2).url().host());
        assertEquals("A & B/人物", f.requests.get(2).url().queryParameter("titles"));
        assertEquals("1", f.requests.get(2).url().queryParameter("explaintext"));
        assertEquals("1", f.requests.get(2).url().queryParameter("exintro"));
        assertEquals("https://creativecommons.org/licenses/by-sa/4.0/", article.licenseUrl());
        assertTrue(article.url().startsWith("https://en.wikipedia.org/wiki/A_%26_B"));
        assertFalse(article.url().contains(" "));
        assertEquals("A person biography.", article.text());
    }

    @Test public void transientWikipediaFailurePreservesVerifiedPersonAndDescription() throws Exception {
        Fixture f = new Fixture(); JsonObject e = entity("P4985", "31", "Q5", "nm31");
        describe(e, "en", "American actor"); sitelink(e, "en", "Actor", "https://en.wikipedia.org/wiki/Actor");
        f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(429, "{}");
        WikidataService.Entity result = f.service.lookup(PERSON, "en");
        assertNotNull(result);
        assertEquals("nm31", result.imdbId());
        assertEquals("American actor", result.description());
        assertNull(result.article());
        assertEquals(3, f.requests.size());
    }

    @Test public void emptyPreferredSummaryFallsBackToEnglishWithActualAttribution() throws Exception {
        for (String preferred : new String[]{article("中文", ""), "{\"query\":{\"pages\":[{\"title\":\"中文\",\"missing\":true}]}}"}) {
            Fixture f = new Fixture(); JsonObject e = bilingualPerson();
            f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(preferred);
            f.reply(article("English Actor", "English biography."));
            WikidataService.Entity result = f.service.lookup(PERSON, "zh-CN");
            assertNotNull("English fallback", result.article());
            assertEquals("English biography.", result.article().text());
            assertEquals("en", result.article().language());
            assertEquals("English Actor", result.article().title());
            assertEquals("https://en.wikipedia.org/wiki/English_Actor", result.article().url());
            assertEquals("en.wikipedia.org", f.requests.get(3).url().host());
            assertEquals(4, f.requests.size());
        }
    }

    @Test public void bothSummariesMissingPreservesMappingAndDescription() throws Exception {
        Fixture f = new Fixture(); JsonObject e = bilingualPerson();
        f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(article("中文", ""));
        f.reply(article("English Actor", ""));
        WikidataService.Entity result = f.service.lookup(PERSON, "zh");
        assertNotNull(result);
        assertEquals("nm31", result.imdbId());
        assertEquals("Actor description", result.description());
        assertNull(result.article());
        assertEquals(4, f.requests.size());
    }

    @Test public void rateLimitedPreferredSummaryDoesNotFetchFallbackOrPoisonCache() throws Exception {
        Fixture f = new Fixture(); JsonObject e = bilingualPerson();
        f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(429, "{}");
        WikidataService.Entity result = f.service.lookup(PERSON, "zh");
        assertNotNull(result);
        assertEquals("Actor description", result.description());
        assertNull(result.article());
        assertEquals(3, f.requests.size());
        f.clock.addAndGet(61_000);
        f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(article("中文", ""));
        f.reply(article("English Actor", "Recovered biography."));
        result = f.service.lookup(PERSON, "zh");
        assertNotNull("Transient failure must not suppress later summary", result.article());
        assertEquals("Recovered biography.", result.article().text());
        assertEquals(7, f.requests.size());
    }

    @Test public void timedOutPreferredSummaryStopsWithoutEnglishRequestAndCanRecover() throws Exception {
        Fixture f = new Fixture(); JsonObject e = bilingualPerson();
        f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(0, "timeout");
        WikidataService.Entity result = f.service.lookup(PERSON, "zh");
        assertNotNull(result);
        assertNull(result.article());
        assertEquals(3, f.requests.size());
        f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(article("中文", "中文简介。"));
        result = f.service.lookup(PERSON, "zh");
        assertNotNull(result.article());
        assertEquals("zh", result.article().language());
        assertEquals(6, f.requests.size());
    }

    private static JsonObject bilingualPerson() {
        JsonObject e = entity("P4985", "31", "Q5", "nm31");
        describe(e, "en", "Actor description");
        sitelink(e, "zh", "中文", "https://zh.wikipedia.org/wiki/中文");
        sitelink(e, "en", "English Actor", "https://en.wikipedia.org/wiki/English_Actor");
        return e;
    }

    @Test public void preferredPrimaryLanguageWinsAndIsNotGuessedFromDescription() throws Exception {
        Fixture f = new Fixture(); JsonObject e = entity("P4985", "31", "Q5", "nm31");
        sitelink(e, "en", "English", "https://en.wikipedia.org/wiki/English");
        sitelink(e, "zh", "中文", "https://zh.wikipedia.org/wiki/中文");
        describe(e, "en", "English description");
        f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(article("中文", "中文简介。"));
        WikidataService.Entity result = f.service.lookup(PERSON, "zh-CN");
        assertEquals("zh.wikipedia.org", f.requests.get(2).url().host());
        assertEquals("zh", result.article().language());
        assertEquals("en", result.descriptionLanguage());
    }

    @Test public void unsafeOrMismatchedSitelinkHostsNeverFetchArticles() throws Exception {
        for (String url : new String[]{"https://en.wikipedia.org.evil.test/wiki/Actor", "http://en.wikipedia.org/wiki/Actor", "https://evil.test/wiki/Actor", "https://user@en.wikipedia.org/wiki/Actor", "https://zh.wikipedia.org/wiki/Actor", "https://en.wikipedia.org:444/wiki/Actor"}) {
            Fixture f = personWithArticle("en", "Actor", url);
            assertNull(url, f.service.lookup(PERSON, "en").article());
            assertEquals(2, f.requests.size());
        }
    }

    @Test public void redirectsAndRateLimitsDoNotRetryOrBecomeNegativeMappings() throws Exception {
        for (int code : new int[]{302, 429, 503}) {
            Fixture f = new Fixture(); f.reply(code, "{}");
            assertThrows(IOException.class, () -> f.service.lookup(MOVIE, "en"));
            assertEquals(1, f.requests.size());
            if (code != 302) {
                assertThrows(IOException.class, () -> f.service.lookup(MOVIE, "en"));
                assertEquals(1, f.requests.size());
                f.clock.addAndGet(61_000);
            }
            f.mapping("P4947", "31", "Q11424", "tt31");
            assertNotNull(f.service.lookup(MOVIE, "en"));
        }
    }

    @Test public void successfulAndNegativeResultsCacheButNegativeExpires() throws Exception {
        Fixture f = new Fixture(); f.reply(bindings());
        assertNull(f.service.lookup(MOVIE, "en"));
        assertNull(f.service.lookup(MOVIE, "en"));
        assertEquals(1, f.requests.size());
        f.clock.addAndGet(301_000); f.mapping("P4947", "31", "Q11424", "tt31");
        WikidataService.Entity result = f.service.lookup(MOVIE, "en");
        assertNotNull(result);
        assertSame(result, f.service.lookup(MOVIE, "en"));
        assertEquals(3, f.requests.size());
    }

    @Test public void interruptionPreventsNetworkEvenWithCachedResult() throws Exception {
        Fixture f = new Fixture(); f.mapping("P4947", "31", "Q11424", "tt31");
        assertNotNull(f.service.lookup(MOVIE, "en"));
        Thread.currentThread().interrupt();
        try { assertThrows(CancellationException.class, () -> f.service.lookup(MOVIE, "en")); }
        finally { Thread.interrupted(); }
        assertEquals(2, f.requests.size());
    }

    @Test public void malformedEntityAndUnsafeQidNeverResolve() throws Exception {
        for (String qid : new String[]{"../Q31", "Q31?x=1", "Q0"}) {
            Fixture f = new Fixture(); f.reply(bindings(qid));
            assertNull(f.service.lookup(MOVIE, "en"));
            assertEquals(1, f.requests.size());
        }
        Fixture f = new Fixture(); f.reply(bindings("Q31"));
        JsonObject e = entity("P4947", "31", "Q11424", "tt31"); e.addProperty("id", "Q32"); f.reply(wrap(e));
        assertNull(f.service.lookup(MOVIE, "en"));
    }

    private static Fixture personWithArticle(String lang, String title, String url) {
        Fixture f = new Fixture(); JsonObject e = entity("P4985", "31", "Q5", "nm31");
        sitelink(e, lang, title, url); f.reply(bindings("Q31")); f.reply(wrap(e)); f.reply(article(title, "A person biography."));
        return f;
    }

    static JsonObject claim(String value, boolean item) {
        JsonObject claim = new JsonObject(); claim.addProperty("rank", "normal");
        JsonObject snak = new JsonObject(); snak.addProperty("snaktype", "value");
        JsonObject data = new JsonObject();
        if (item) { JsonObject id = new JsonObject(); id.addProperty("id", value); data.add("value", id); }
        else data.addProperty("value", value);
        snak.add("datavalue", data); claim.add("mainsnak", snak); return claim;
    }

    static JsonObject entity(String property, String id, String kind, String imdb) {
        JsonObject entity = new JsonObject(); entity.addProperty("id", "Q31");
        JsonObject claims = new JsonObject();
        for (String[] pair : new String[][]{{property, id}, {"P31", kind}, {"P345", imdb}}) {
            if (pair[1].isEmpty()) continue;
            JsonArray list = new JsonArray(); list.add(claim(pair[1], pair[0].equals("P31"))); claims.add(pair[0], list);
        }
        entity.add("claims", claims); return entity;
    }

    static void sitelink(JsonObject entity, String language, String title, String url) {
        if (!entity.has("sitelinks")) entity.add("sitelinks", new JsonObject());
        JsonObject link = new JsonObject(); link.addProperty("site", language + "wiki"); link.addProperty("title", title); link.addProperty("url", url);
        entity.getAsJsonObject("sitelinks").add(language + "wiki", link);
    }

    static void describe(JsonObject entity, String language, String value) {
        JsonObject descriptions = new JsonObject(); JsonObject description = new JsonObject();
        description.addProperty("language", language); description.addProperty("value", value); descriptions.add(language, description); entity.add("descriptions", descriptions);
    }

    static String wrap(JsonObject entity) { JsonObject all = new JsonObject(); all.add("Q31", entity); JsonObject root = new JsonObject(); root.add("entities", all); return root.toString(); }
    static String bindings(String... qids) {
        JsonArray list = new JsonArray();
        for (String qid : qids) { JsonObject item = new JsonObject(); item.addProperty("type", "uri"); item.addProperty("value", "http://www.wikidata.org/entity/" + qid); JsonObject row = new JsonObject(); row.add("item", item); list.add(row); }
        JsonObject results = new JsonObject(); results.add("bindings", list); JsonObject root = new JsonObject(); root.add("results", results); return root.toString();
    }
    static String article(String title, String text) { JsonObject page = new JsonObject(); page.addProperty("title", title); page.addProperty("ns", 0); page.addProperty("extract", text); JsonArray pages = new JsonArray(); pages.add(page); JsonObject query = new JsonObject(); query.add("pages", pages); JsonObject root = new JsonObject(); root.add("query", query); return root.toString(); }

    static final class Fixture {
        final List<Request> requests = new ArrayList<>();
        final ArrayDeque<Reply> replies = new ArrayDeque<>();
        final AtomicLong clock = new AtomicLong(1000);
        final OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.add(chain.request());
            Reply reply = replies.poll();
            if (reply == null) throw new AssertionError("Unexpected HTTP request " + chain.request().url());
            if (reply.code == 0) throw new java.net.SocketTimeoutException("Fixture timeout");
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(reply.code).message("fixture")
                    .header("Retry-After", "60").header("Location", "https://evil.test/")
                    .body(ResponseBody.create(okhttp3.MediaType.get("application/json"), reply.body)).build();
        }).build();
        final WikidataService service = new WikidataService(client, clock::get);
        Fixture() { CLIENTS.add(client); }
        void reply(String body) { reply(200, body); }
        void reply(int code, String body) { replies.add(new Reply(code, body)); }
        void mapping(String property, String id, String kind, String imdb) { reply(bindings("Q31")); reply(wrap(entity(property, id, kind, imdb))); }
    }
    record Reply(int code, String body) {}
}
