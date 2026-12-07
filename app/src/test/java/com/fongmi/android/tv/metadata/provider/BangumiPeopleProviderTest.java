package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataPeople.Credit;
import com.fongmi.android.tv.metadata.MetadataPeople.CreditKind;
import com.fongmi.android.tv.metadata.MetadataPeople.EntityKind;
import com.fongmi.android.tv.metadata.MetadataPeople.Ref;
import org.junit.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.*;

public class BangumiPeopleProviderTest {
    private static final Resource RESOURCE = new Resource("config", "site", "vod");
    private static final Identity SUBJECT = new Identity(Source.BANGUMI, MediaType.TV, "123");
    private static final Ref PERSON = new Ref(Source.BANGUMI, "7", EntityKind.PERSON);
    private static final String PERSON_BODY = """
            {"id":7,"type":1,"name":"Original","summary":"A<br>B", "career":["writer","director"],
            "images":{"large":"https://img.bgm.tv/large.jpg","medium":"https://img.bgm.tv/medium.jpg"},
            "infobox":[{"key":"别名","value":[{"v":"笔名"},{"v":"笔名"}]},{"key":"生日","value":"2000-01-01"}]}
            """;
    private final Fixture http = new Fixture();
    private final MutableClock clock = new MutableClock();
    private final List<Long> delays = new ArrayList<>();
    private final BangumiMetadataProvider provider = new BangumiMetadataProvider(http,
            HttpUrl.get("https://fixture.invalid/"), clock, millis -> {
                delays.add(millis);
                clock.now += millis;
                return CompletableFuture.completedFuture(null);
            });

    @Test public void subjectPeoplePreserveKindsCareersAndRelationWithoutCharacters() throws Exception {
        http.body = """
                [{"id":7,"type":1,"name":"作者","relation":"原作","career":["writer"],
                "images":{"large":"https://img.bgm.tv/a.jpg"},"eps":"全篇"},
                {"id":8,"type":2,"name":"公司","relation":"动画制作","career":["producer"],"images":null,"eps":"1-12"},
                {"id":9,"type":3,"name":"团体","relation":"音乐","career":["artist"],"eps":"OP"}]
                """;
        var result = provider.people(RESOURCE, SUBJECT, "zh-CN");
        assertEquals(3, result.size());
        assertTrue(result.stream().allMatch(c -> c.creditKind() == CreditKind.CREW));
        assertEquals(PERSON, result.get(0).ref());
        assertEquals("作者", result.get(0).name());
        assertTrue(result.get(0).role().contains("原作"));
        assertTrue(result.get(0).role().contains("writer"));
        assertTrue(result.get(0).role().contains("全篇"));
        assertEquals("https://img.bgm.tv/a.jpg", result.get(0).portrait());
        assertEquals(EntityKind.COMPANY, result.get(1).ref().kind());
        assertEquals("", result.get(1).portrait());
        assertEquals(EntityKind.GROUP, result.get(2).ref().kind());
        assertEquals("/v0/subjects/123/persons", http.requests.get(0).url().encodedPath());
        assertNull(http.requests.get(0).url().query());
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
    }

    @Test public void subjectRelationOverridesGlobalCareerAndUnknownDoesNotGuess() throws Exception {
        http.body = """
                [{"id":7,"type":1,"name":"Director","relation":"导演","career":["actor"]},
                {"id":8,"type":1,"name":"Voice","relation":"声优","career":["director"]},
                {"id":9,"type":1,"name":"Episode director","relation":"演出","career":["actor"]},
                {"id":10,"type":1,"name":"Animator","relation":"作画","career":["actor"]},
                {"id":11,"type":1,"name":"Unknown","relation":"未知","career":["actor"]},
                {"id":12,"type":1,"name":"No relation","career":["actor"],"eps":"演员"},
                {"id":13,"type":2,"name":"Company","relation":"声优","career":["actor"]},
                {"id":14,"type":3,"name":"Group","relation":"演员","career":["actor"]}]
                """;
        var result = provider.people(RESOURCE, SUBJECT, "zh");
        assertEquals(List.of(CreditKind.CREW, CreditKind.CAST, CreditKind.CREW, CreditKind.CREW,
                CreditKind.UNKNOWN, CreditKind.UNKNOWN, CreditKind.CREW, CreditKind.CREW),
                result.stream().map(Credit::creditKind).toList());
        assertEquals("导演 / actor", result.get(0).role());
        assertEquals("声优 / director", result.get(1).role());
        assertEquals("actor / 演员", result.get(5).role());
        assertEquals(EntityKind.COMPANY, result.get(6).ref().kind());
        assertEquals(EntityKind.GROUP, result.get(7).ref().kind());
    }

    @Test public void emptyRelationArraysAreCompleteSuccess() throws Exception {
        http.body = "[]";
        assertTrue(provider.people(RESOURCE, SUBJECT, "").isEmpty());
        var works = provider.personWorks(RESOURCE, PERSON, "");
        assertTrue(works.items().isEmpty());
        assertTrue(works.complete());
    }

    @Test public void malformedPeopleNeverBecomeEmptySuccess() {
        for (String body : List.of("null", "{}", "{\"error\":\"blocked\"}", "{\"data\":[]}",
                "[null]", "[{}]", "[{\"id\":7,\"type\":4,\"name\":\"bad\"}]",
                "[{\"id\":7,\"type\":1,\"name\":\"bad\",\"career\":{}}]")) {
            http.body = body;
            assertThrows(body, IOException.class, () -> provider.people(RESOURCE, SUBJECT, ""));
        }
    }

    @Test public void personChecksIdentityAndMapsNullableInfoboxAndPortrait() throws Exception {
        http.body = PERSON_BODY;
        var person = provider.person(RESOURCE, PERSON, "zh-CN");
        assertEquals(PERSON, person.ref());
        assertEquals("Original", person.name());
        assertEquals("A\nB", person.biography());
        assertTrue(person.attributes().stream().anyMatch(a -> a.label().equals("别名") && a.value().equals("笔名")));
        assertTrue(person.attributes().stream().anyMatch(a -> a.value().contains("writer")));
        assertEquals("https://img.bgm.tv/large.jpg", person.portrait());
        assertEquals("/v0/persons/7", http.requests.get(0).url().encodedPath());
        http.body = "{\"id\":7,\"type\":1,\"name\":\"No photo\",\"images\":null,\"infobox\":null}";
        person = provider.person(RESOURCE, PERSON, "");
        assertEquals("", person.portrait());
        assertTrue(person.attributes().isEmpty());
    }

    @Test public void companyPersonRemainsCompany() throws Exception {
        http.body = "{\"id\":8,\"type\":2,\"name\":\"Studio\",\"career\":[\"producer\"]}";
        var company = provider.person(RESOURCE, new Ref(Source.BANGUMI, "8", EntityKind.COMPANY), "");
        assertEquals(EntityKind.COMPANY, company.ref().kind());
        assertEquals("Studio", company.name());
    }

    @Test public void wrongIdWrongKindAndMalformedPersonFailAcrossSections() {
        for (String body : List.of("null", "[]", "{}", "{\"error\":\"challenge\"}",
                "{\"id\":8,\"type\":1,\"name\":\"wrong\"}",
                "{\"id\":7,\"type\":2,\"name\":\"wrong\"}",
                "{\"id\":7,\"type\":1,\"name\":\"bad\",\"infobox\":{}}",
                "{\"id\":7,\"type\":1,\"name\":\"bad\",\"images\":[]}")) {
            http.body = body;
            assertThrows(body, IOException.class, () -> provider.person(RESOURCE, PERSON, ""));
            assertThrows(body, IOException.class, () -> provider.personPhotos(RESOURCE, PERSON, ""));
        }
    }

    @Test public void photoSizesYieldOneBestSafePortraitNotAnAlbum() throws Exception {
        http.body = PERSON_BODY;
        var photos = provider.personPhotos(RESOURCE, PERSON, "");
        assertEquals(List.of("https://img.bgm.tv/large.jpg"), photos.items());
        assertTrue(photos.complete());
        http.body = """
                {"id":7,"type":1,"name":"Person","images":{"large":"javascript:alert(1)",
                "medium":"https://img.bgm.tv/medium.jpg","small":"https://img.bgm.tv/small.jpg"}}
                """;
        assertEquals(List.of("https://img.bgm.tv/medium.jpg"), provider.personPhotos(RESOURCE, PERSON, "").items());
        http.body = "{\"id\":7,\"type\":1,\"name\":\"Person\",\"images\":null}";
        photos = provider.personPhotos(RESOURCE, PERSON, "");
        assertTrue(photos.items().isEmpty());
        assertTrue(photos.complete());
    }

    @Test public void worksKeepNativeTypeAndParticipationDescriptorWithoutTvCoercion() throws Exception {
        http.body = """
                [{"id":10,"type":2,"name":"Original","name_cn":"作品",
                "staff":"原作","eps":"1-3, 5","image":"https://img.bgm.tv/work.jpg"},
                {"id":11,"type":1,"name":"Book","name_cn":"","staff":"作者","eps":"全卷","image":null}]
                """;
        var works = provider.personWorks(RESOURCE, PERSON, "");
        assertEquals(2, works.items().size());
        assertTrue(works.complete());
        var work = works.items().get(0);
        assertEquals(Source.BANGUMI, work.source());
        assertEquals("10", work.id());
        assertEquals("2", work.nativeType());
        assertEquals("作品", work.title());
        assertEquals("Original", work.originalTitle());
        assertEquals(0, work.year());
        assertEquals("https://img.bgm.tv/work.jpg", work.poster());
        assertTrue(work.role().contains("原作"));
        assertTrue(work.role().contains("1-3, 5"));
        assertEquals("原作", work.participation());
        assertEquals("1", works.items().get(1).nativeType());
        assertTrue(works.items().get(1).role().contains("全卷"));
        assertEquals("/v0/persons/7/subjects", http.requests.get(0).url().encodedPath());
        assertNull(http.requests.get(0).url().query());
    }

    @Test public void malformedWorksDoNotLookComplete() {
        for (String body : List.of("null", "{}", "{\"data\":[]}", "[{}]", "[null]",
                "[{\"id\":10,\"type\":2,\"name\":\"Work\",\"eps\":3}]")) {
            http.body = body;
            assertThrows(body, IOException.class, () -> provider.personWorks(RESOURCE, PERSON, ""));
        }
    }

    @Test public void worksArrayIsNotClientTruncatedAndImageIsOptional() throws Exception {
        String item = "{\"id\":10,\"type\":2,\"name\":\"Work\",\"name_cn\":\"\",\"staff\":\"writer\",\"eps\":\"全篇\"}";
        http.body = "[" + String.join(",", java.util.Collections.nCopies(75, item)) + "]";
        var works = provider.personWorks(RESOURCE, PERSON, "");
        assertEquals(75, works.items().size());
        assertTrue(works.complete());
        assertEquals("", works.items().get(0).poster());
    }

    @Test public void photosUseSmallSizeAndRejectCredentialBearingUrl() throws Exception {
        http.body = """
                {"id":7,"type":1,"name":"Person","images":{"large":"https://user:pass@img.bgm.tv/private.jpg",
                "small":"https://img.bgm.tv/small.jpg","grid":"https://img.bgm.tv/grid.jpg"}}
                """;
        assertEquals(List.of("https://img.bgm.tv/small.jpg"), provider.personPhotos(RESOURCE, PERSON, "").items());
    }

    @Test public void sourceAndKindGateRejectBeforeIoAndDisabledReturnsNull() throws Exception {
        Ref foreign = new Ref(Source.TMDB, "7", EntityKind.PERSON);
        assertThrows(IllegalArgumentException.class, () -> provider.person(RESOURCE, foreign, ""));
        assertThrows(IllegalArgumentException.class, () -> provider.personPhotos(RESOURCE, foreign, ""));
        assertThrows(IllegalArgumentException.class, () -> provider.personWorks(RESOURCE, foreign, ""));
        assertThrows(IllegalArgumentException.class, () -> provider.people(RESOURCE, new Identity(Source.TMDB, MediaType.TV, "123"), ""));
        assertThrows(IllegalArgumentException.class, () -> provider.person(RESOURCE, new Ref(Source.BANGUMI, "7", EntityKind.UNKNOWN), ""));
        Resource disabled = new Resource("", "site", "vod");
        assertNull(provider.people(disabled, SUBJECT, ""));
        assertNull(provider.person(disabled, PERSON, ""));
        assertNull(provider.personPhotos(disabled, PERSON, ""));
        assertNull(provider.personWorks(disabled, PERSON, ""));
        assertTrue(http.requests.isEmpty());
    }

    @Test public void peopleSearchUsesStrictExistingTransportWithoutEagerDetail() throws Exception {
        Query query = new Query("作品", 2020, MediaType.TV, "zh-CN");
        http.body = "{\"data\":[{\"id\":123,\"type\":2,\"name\":\"作品\",\"platform\":\"TV\",\"date\":\"2020-01-01\"}]}";
        var found = provider.searchPeople(RESOURCE, query);
        assertEquals(1, found.size());
        assertEquals(SUBJECT, found.get(0).identity());
        assertEquals(1, http.requests.size());
        assertEquals("/v0/search/subjects", http.requests.get(0).url().encodedPath());
        assertEquals("POST", http.requests.get(0).method());
        Buffer body = new Buffer();
        http.requests.get(0).body().writeTo(body);
        assertFalse(body.readUtf8().contains("vod"));
        http.body = "{\"error\":\"blocked\"}";
        assertThrows(IOException.class, () -> provider.searchPeople(RESOURCE, query));
    }

    @Test public void peopleSearchRejectsMalformedSupportedRowsWithoutChangingLegacySearch() throws Exception {
        Query query = new Query("Film", 2020, MediaType.TV, "");
        for (String row : List.of(
                "{\"id\":0,\"type\":2,\"name\":\"Film\"}",
                "{\"type\":2,\"name\":\"Film\"}",
                "{\"id\":123,\"type\":2}",
                "{\"id\":123,\"type\":6,\"name\":\" \"}")) {
            http.body = "{\"data\":[" + row + "]}";
            assertTrue(provider.search(RESOURCE, query).isEmpty());
            assertThrows(row, IOException.class, () -> provider.searchPeople(RESOURCE, query));
        }
    }

    @Test public void peopleSearchRejectsErrorEnvelopeEvenWithData() throws Exception {
        Query query = new Query("Film", 2020, MediaType.TV, "");
        http.body = "{\"error\":\"challenge\",\"data\":[]}";
        assertTrue(provider.search(RESOURCE, query).isEmpty());
        assertThrows(IOException.class, () -> provider.searchPeople(RESOURCE, query));
    }

    @Test public void peopleSearchDistinguishesUnsupportedTypesFromMalformedTypesAndRows() throws Exception {
        Query query = new Query("Film", 2020, MediaType.TV, "");
        http.body = "{\"data\":[]}";
        assertTrue(provider.searchPeople(RESOURCE, query).isEmpty());
        http.body = "{\"data\":[{\"id\":10,\"type\":1,\"name\":\"Book\"}]}";
        assertTrue(provider.searchPeople(RESOURCE, query).isEmpty());
        for (String row : List.of("null", "{}", "{\"id\":123,\"name\":\"Film\"}",
                "{\"id\":123,\"type\":\"broken\",\"name\":\"Film\"}",
                "{\"id\":123,\"type\":2,\"name\":{}}")) {
            http.body = "{\"data\":[" + row + "]}";
            assertThrows(row, IOException.class, () -> provider.searchPeople(RESOURCE, query));
        }
    }

    @Test public void peopleSearchRejectsCancellationAfterResponse() {
        http.body = "{\"data\":[]}";
        http.onExecute = () -> Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> provider.searchPeople(RESOURCE,
                    new Query("Film", 2020, MediaType.TV, "")));
        } finally {
            Thread.interrupted();
        }
        assertEquals(1, http.requests.size());
    }

    @Test public void errorsAndCooldownRemainSharedWithLegacyTransport() throws Exception {
        http.body = "[]";
        provider.people(RESOURCE, SUBJECT, "");
        provider.personWorks(RESOURCE, PERSON, "");
        assertEquals(List.of(1000L), delays);
        assertTrue(http.requests.get(0).header("User-Agent").contains("WebHomeTV"));
        assertEquals("application/json", http.requests.get(0).header("Accept"));
        http.code = 429;
        assertThrows(IOException.class, () -> provider.personWorks(RESOURCE, PERSON, ""));
        int count = http.requests.size();
        assertThrows(IOException.class, () -> provider.search(RESOURCE, new Query("x", 0, MediaType.UNKNOWN, "")));
        assertEquals(count, http.requests.size());
    }

    @Test public void notFoundAndHttpErrorsAreNotSuccessfulEmptyPeople() {
        for (int code : List.of(404, 500)) {
            http.code = code;
            assertThrows(IOException.class, () -> provider.people(RESOURCE, SUBJECT, ""));
            assertThrows(IOException.class, () -> provider.person(RESOURCE, PERSON, ""));
            assertThrows(IOException.class, () -> provider.personPhotos(RESOURCE, PERSON, ""));
            assertThrows(IOException.class, () -> provider.personWorks(RESOURCE, PERSON, ""));
        }
    }

    @Test public void interruptionDuringResponseDoesNotReturnAcceptedPeople() {
        http.body = "[]";
        http.onExecute = () -> Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> provider.people(RESOURCE, SUBJECT, ""));
        } finally {
            Thread.interrupted();
        }
        assertEquals(1, http.requests.size());
    }

    @Test public void interruptionBeforeRequestPreventsIo() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> provider.people(RESOURCE, SUBJECT, ""));
            assertThrows(InterruptedException.class, () -> provider.person(RESOURCE, PERSON, ""));
            assertThrows(InterruptedException.class, () -> provider.personPhotos(RESOURCE, PERSON, ""));
            assertThrows(InterruptedException.class, () -> provider.personWorks(RESOURCE, PERSON, ""));
        } finally {
            Thread.interrupted();
        }
        assertTrue(http.requests.isEmpty());
    }

    private static final class MutableClock extends Clock {
        long now;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
        @Override public long millis() { return now; }
    }

    private static final class Fixture implements Call.Factory {
        String body = "{}";
        int code = 200;
        Runnable onExecute;
        final List<Request> requests = new ArrayList<>();
        @Override public Call newCall(Request request) {
            requests.add(request);
            return (Call) java.lang.reflect.Proxy.newProxyInstance(Call.class.getClassLoader(), new Class<?>[]{Call.class}, (proxy, method, args) -> {
                return switch (method.getName()) {
                    case "request" -> request;
                    case "timeout" -> new okio.Timeout();
                    case "execute" -> {
                        if (onExecute != null) onExecute.run();
                        yield new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                                .code(code).message("fixture").body(ResponseBody.create(body, okhttp3.MediaType.get("application/json"))).build();
                    }
                    case "isExecuted", "isCanceled" -> false;
                    case "cancel" -> null;
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });
        }
    }
}
