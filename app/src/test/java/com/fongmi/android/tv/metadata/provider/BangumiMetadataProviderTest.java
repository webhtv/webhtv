package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.Availability;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.google.gson.JsonParser;
import org.junit.Test;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import static org.junit.Assert.*;

public class BangumiMetadataProviderTest {
    private static final Resource RESOURCE = new Resource("private-config", "private-site", "private-vod");
    private static final Query QUERY = new Query("测试", 2020, MediaType.MOVIE, "zh-CN");
    private static final String SUBJECT = """
            {"id":123,"type":2,"name":"Original","name_cn":"中文","platform":"TV","date":"2020-01-02",
            "summary":"Summary","images":{"large":"https://img.bgm.tv/a.jpg"},"rating":{"score":8.2},
            "infobox":[{"key":"类型","value":"科幻"},{"key":"国家/地区","value":"日本"},
            {"key":"主演","value":[{"v":"甲"},{"v":"乙"}]},{"key":"导演","value":"丙"}]}""";
    private final Fixture http = new Fixture();
    private final MutableClock clock = new MutableClock();
    private final List<Long> delays = new ArrayList<>();
    private final BangumiMetadataProvider provider = new BangumiMetadataProvider(http, HttpUrl.get("https://fixture.invalid/"), clock, millis -> {
        delays.add(millis);
        clock.now += millis;
        return CompletableFuture.completedFuture(null);
    });

    @Test public void searchPreservesResponseCardFieldsWithoutDetailRequests() throws Exception {
        http.body = "{data:[" + SUBJECT + "]}";
        Candidate candidate = provider.search(RESOURCE, QUERY).get(0);
        assertEquals("2020-01-02", candidate.subtitle());
        assertEquals("Summary", candidate.overview());
        assertEquals("https://img.bgm.tv/a.jpg", candidate.poster());
        assertEquals(new Rating(Source.BANGUMI, 8.2, 10), candidate.rating());
        assertEquals(1, http.requests.size());
        assertEquals("/v0/search/subjects", http.requests.get(0).url().encodedPath());
    }

    @Test public void searchKeepsSparseCardsAndIgnoresMalformedRatings() throws Exception {
        StringJoiner rows = new StringJoiner(",", "{data:[", "]}");
        int id = 1;
        for (String rating : List.of("null", "{}", "[]", "{score:0}", "{score:-1}",
                "{score:11}", "{score:'NaN'}", "{score:'Infinity'}", "{score:'bad'}")) {
            rows.add("{id:" + id++ + ",type:2,name:'Sparse',rating:" + rating + "}");
        }
        rows.add("{id:10,type:2,name:'Missing'}");
        http.body = rows.toString();
        List<Candidate> candidates = provider.search(RESOURCE, QUERY);
        assertEquals(10, candidates.size());
        for (Candidate candidate : candidates) {
            assertEquals("", candidate.subtitle());
            assertEquals("", candidate.overview());
            assertEquals("", candidate.poster());
            assertNull(candidate.rating());
        }
        assertEquals(1, http.requests.size());
    }

    @Test public void productionNoArgCtorAndResourceAvailability() throws Exception {
        BangumiMetadataProvider production = new BangumiMetadataProvider();
        assertEquals(Source.BANGUMI, production.source());
        assertEquals(Availability.AVAILABLE, production.availability(RESOURCE));
        assertEquals(Availability.DISABLED, production.availability(new Resource("", "site", "vod")));
        assertTrue(production.search(new Resource("", "site", "vod"), QUERY).isEmpty());
        assertNull(production.detail(new Resource("", "site", "vod"), id("123"), "zh-CN"));
    }

    @Test public void searchUsesOfficialPostContractAndNeverLeaksResource() throws Exception {
        http.body = "{\"data\":[" + SUBJECT + "]}";
        List<Candidate> result = provider.search(RESOURCE, QUERY);
        assertEquals(1, result.size());
        assertEquals(new Identity(Source.BANGUMI, MediaType.TV, "123"), result.get(0).identity());
        assertEquals("中文", result.get(0).title());
        assertEquals(2020, result.get(0).year());
        Request request = http.requests.get(0);
        assertEquals("POST", request.method());
        assertEquals("/v0/search/subjects", request.url().encodedPath());
        assertEquals("10", request.url().queryParameter("limit"));
        Buffer buffer = new Buffer(); request.body().writeTo(buffer);
        assertEquals(JsonParser.parseString("{\"keyword\":\"测试\",\"filter\":{\"type\":[2,6]}}"), JsonParser.parseString(buffer.readUtf8()));
        assertTrue(request.header("User-Agent").startsWith("Silent1566/WebHomeTV/"));
        assertTrue(request.header("User-Agent").contains("https://github.com/Silent1566/webhtv"));
        assertEquals("application/json", request.header("Accept"));
        assertNull(request.header("Authorization"));
        assertNull(request.header("Cookie"));
        assertTrue(http.timeoutNanos > 0);
    }

    @Test public void detailUsesOnlySubjectFieldsAndAttributableRating() throws Exception {
        http.body = SUBJECT;
        DetailMetadata value = provider.detail(RESOURCE, id("123"), "zh-CN");
        assertEquals("GET", http.requests.get(0).method());
        assertEquals("/v0/subjects/123", http.requests.get(0).url().encodedPath());
        assertEquals("中文", value.title()); assertEquals("Summary", value.overview());
        assertEquals("https://img.bgm.tv/a.jpg", value.poster()); assertEquals("", value.backdrop());
        assertEquals("科幻", value.genre()); assertEquals("日本", value.region());
        assertEquals("甲 / 乙", value.actors()); assertEquals("丙", value.directors());
        assertEquals(new Rating(Source.BANGUMI, 8.2, 10), value.rating());
        assertEquals(1, http.requests.size());
    }

    @Test public void infoboxSeparatesLanguageRegionAndStaffRoles() throws Exception {
        http.body = """
                {"id":123,"type":6,"name":"Original","platform":"TV","summary":"Summary",
                "infobox":[{"key":"语言","value":"日语"},{"key":"地区","value":"关东"},
                {"key":"话数","value":"12"},{"key":"声优","value":[{"v":"声一"}]},{"key":"关联人物","value":"某制作组"}]}""";
        DetailMetadata value = provider.detail(RESOURCE, id("123"), "zh");
        assertEquals("", value.region());
        assertEquals("", value.actors());
        assertEquals("", value.directors());
    }

    @Test public void exactIdsAndProviderEvidenceOnly() throws Exception {
        http.body = """
                {"data":[{"id":1.5,"type":2,"name":"bad"},{"id":1e2,"type":2,"name":"bad"},
                {"id":0,"type":2,"name":"bad"},{"id":12,"type":1,"name":"book"},
                {"id":9007199254740993,"type":6,"name":"valid","eps":1,"images":{"large":"file:///bad"}}]}""";
        var values = provider.search(RESOURCE, QUERY);
        assertEquals(1, values.size());
        assertEquals("9007199254740993", values.get(0).identity().id());
        assertEquals(MediaType.UNKNOWN, values.get(0).identity().type());
        assertEquals("", values.get(0).poster());
    }

    @Test public void noneIsDistinctFromMalformedOrFailed() throws Exception {
        http.body = "{\"data\":[]}"; assertTrue(provider.search(RESOURCE, QUERY).isEmpty());
        for (String invalid : List.of("{}", "[]", "not json", "{\"data\":null}", "{\"data\":[\"bad\"]}")) {
            http.body = invalid;
            assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        }
        http.code = 500; assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        http.code = 404; assertNull(provider.detail(RESOURCE, id("123"), "zh"));
    }

    @Test public void rejectsMismatchedDetailAndHandlesMissingOptionalFields() throws Exception {
        http.body = SUBJECT; assertThrows(IOException.class, () -> provider.detail(RESOURCE, id("124"), "zh"));
        http.body = """
                {"id":123,"type":2,"name":"Original","rating":{"score":99},"images":{"large":"javascript:bad"}}""";
        var value = provider.detail(RESOURCE, id("123"), "en");
        assertEquals("Original", value.title()); assertNull(value.rating()); assertEquals("", value.poster());
        assertEquals("", value.actors()); assertEquals("", value.directors());
    }

    @Test public void cooldownHonorsRetryAfterWithoutSleepingOrRetrying() throws Exception {
        http.code = 429; http.retryAfter = "120";
        assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        long now = clock.now;
        assertThrows(IOException.class, () -> provider.detail(RESOURCE, id("123"), "zh"));
        assertEquals(now, clock.now); assertEquals(1, http.requests.size());
        clock.now += 120000; http.code = 200; http.body = SUBJECT;
        assertNotNull(provider.detail(RESOURCE, id("123"), "zh"));
    }

    @Test public void rejectsRespectHttpDateAndBoundedOverflowRetryAfter() throws Exception {
        http.code = 403; http.retryAfter = "Thu, 1 Jan 1970 00:02:00 GMT";
        assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        clock.now = 119999;
        assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        assertEquals(1, http.requests.size());
        clock.now = 120000; http.code = 429; http.retryAfter = "9999999999999999999999999";
        assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        clock.now += 60000;
        assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        assertEquals(2, http.requests.size());
        clock.now += 86400000;
        assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        assertEquals(2, http.requests.size());
    }

    @Test public void boundsResultsAndSpacesRequestsViaScheduler() throws Exception {
        StringJoiner values = new StringJoiner(",", "{\"data\":[", "]}");
        for (int i=1;i<=40;i++) values.add("{\"id\":" + i + ",\"type\":2,\"platform\":\"剧场版\",\"name\":\"X\"}");
        http.body = values.toString();
        assertEquals(10, provider.search(RESOURCE, QUERY).size());
        provider.search(RESOURCE, QUERY);
        assertEquals(List.of(1000L), delays);
        assertEquals(1000, clock.now);
        assertEquals(MediaType.MOVIE, provider.search(RESOURCE, QUERY).get(0).identity().type());
    }

    @Test public void secondCallerWaitsAndExecutesAfterFirstFinishesWithMinInterval() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicBoolean overlapped = new AtomicBoolean();
        Fixture blockingHttp = new Fixture();
        blockingHttp.body = "{\"data\":[]}";
        blockingHttp.onCall = () -> {
            if (active.incrementAndGet() > 1) overlapped.set(true);
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            clock.now += 400;
            active.decrementAndGet();
        };
        BangumiMetadataProvider serialized = new BangumiMetadataProvider(blockingHttp, HttpUrl.get("https://fixture.invalid/"), clock, millis -> {
            delays.add(millis);
            clock.now += millis;
            return CompletableFuture.completedFuture(null);
        });
        FutureTask<List<Candidate>> first = new FutureTask<>(() -> serialized.search(RESOURCE, QUERY));
        FutureTask<List<Candidate>> second = new FutureTask<>(() -> serialized.search(RESOURCE, QUERY));
        new Thread(first).start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        Thread secondThread = new Thread(second);
        secondThread.start();
        awaitWaiting(secondThread);
        assertEquals(1, blockingHttp.requests.size());
        release.countDown();
        assertTrue(first.get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(second.get(5, TimeUnit.SECONDS).isEmpty());
        assertFalse(overlapped.get());
        assertEquals(2, blockingHttp.requests.size());
        assertEquals(List.of(1000L), delays);
        assertEquals(1800L, clock.now);
    }

    @Test public void thirdCallerRejectsWhileFirstActiveAndSecondWaiting() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Fixture blockingHttp = new Fixture();
        blockingHttp.body = "{\"data\":[]}";
        blockingHttp.onCall = () -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        };
        BangumiMetadataProvider serialized = new BangumiMetadataProvider(blockingHttp, HttpUrl.get("https://fixture.invalid/"), clock,
                millis -> CompletableFuture.completedFuture(null));
        FutureTask<List<Candidate>> first = new FutureTask<>(() -> serialized.search(RESOURCE, QUERY));
        FutureTask<List<Candidate>> second = new FutureTask<>(() -> serialized.search(RESOURCE, QUERY));
        new Thread(first).start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        Thread secondThread = new Thread(second);
        secondThread.start();
        awaitWaiting(secondThread);
        try {
            assertThrows(IOException.class, () -> serialized.search(RESOURCE, QUERY));
            assertEquals(1, blockingHttp.requests.size());
        } finally {
            release.countDown();
        }
        assertTrue(first.get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(second.get(5, TimeUnit.SECONDS).isEmpty());
        assertEquals(2, blockingHttp.requests.size());
    }

    @Test public void waiterCancellationReleasesWaiterSlotForNextCaller() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Fixture blockingHttp = new Fixture();
        blockingHttp.body = "{\"data\":[]}";
        blockingHttp.onCall = () -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        };
        BangumiMetadataProvider serialized = new BangumiMetadataProvider(blockingHttp, HttpUrl.get("https://fixture.invalid/"), clock,
                millis -> CompletableFuture.completedFuture(null));
        FutureTask<List<Candidate>> first = new FutureTask<>(() -> serialized.search(RESOURCE, QUERY));
        FutureTask<List<Candidate>> second = new FutureTask<>(() -> serialized.search(RESOURCE, QUERY));
        FutureTask<List<Candidate>> third = new FutureTask<>(() -> serialized.search(RESOURCE, QUERY));
        new Thread(first).start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        Thread secondThread = new Thread(second);
        secondThread.start();
        awaitWaiting(secondThread);
        secondThread.interrupt();
        java.util.concurrent.ExecutionException error = assertThrows(java.util.concurrent.ExecutionException.class,
                () -> second.get(5, TimeUnit.SECONDS));
        assertTrue(error.getCause() instanceof InterruptedException);

        Thread thirdThread = new Thread(third);
        thirdThread.start();
        awaitWaiting(thirdThread);
        release.countDown();
        assertTrue(first.get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(third.get(5, TimeUnit.SECONDS).isEmpty());
        assertEquals(2, blockingHttp.requests.size());
    }

    @Test public void waiterTimeoutAndPostAdmissionCooldownRejectCleanly() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Fixture blockingHttp = new Fixture();
        blockingHttp.body = "{\"data\":[]}";
        blockingHttp.onCall = () -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        };
        BangumiMetadataProvider shortWait = new BangumiMetadataProvider(blockingHttp, HttpUrl.get("https://fixture.invalid/"), clock,
                millis -> CompletableFuture.completedFuture(null), 40L);
        FutureTask<List<Candidate>> first = new FutureTask<>(() -> shortWait.search(RESOURCE, QUERY));
        new Thread(first).start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        try {
            assertThrows(IOException.class, () -> shortWait.search(RESOURCE, QUERY));
            assertEquals(1, blockingHttp.requests.size());
        } finally {
            release.countDown();
        }
        assertTrue(first.get(5, TimeUnit.SECONDS).isEmpty());

        Fixture cooldownHttp = new Fixture();
        cooldownHttp.body = "{\"data\":[]}";
        cooldownHttp.code = 429;
        cooldownHttp.retryAfter = "120";
        CountDownLatch enteredReject = new CountDownLatch(1);
        CountDownLatch releaseReject = new CountDownLatch(1);
        cooldownHttp.onCall = () -> {
            enteredReject.countDown();
            try { releaseReject.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        };
        BangumiMetadataProvider cooldown = new BangumiMetadataProvider(cooldownHttp, HttpUrl.get("https://fixture.invalid/"), clock, millis -> {
            delays.add(millis);
            clock.now += millis;
            return CompletableFuture.completedFuture(null);
        });
        FutureTask<List<Candidate>> rejecting = new FutureTask<>(() -> cooldown.search(RESOURCE, QUERY));
        FutureTask<List<Candidate>> waiting = new FutureTask<>(() -> cooldown.search(RESOURCE, QUERY));
        new Thread(rejecting).start();
        assertTrue(enteredReject.await(5, TimeUnit.SECONDS));
        Thread waitingThread = new Thread(waiting);
        waitingThread.start();
        awaitWaiting(waitingThread);
        releaseReject.countDown();
        assertTrue(assertThrows(java.util.concurrent.ExecutionException.class,
                () -> rejecting.get(5, TimeUnit.SECONDS)).getCause() instanceof IOException);
        assertTrue(assertThrows(java.util.concurrent.ExecutionException.class,
                () -> waiting.get(5, TimeUnit.SECONDS)).getCause() instanceof IOException);
        assertEquals(1, cooldownHttp.requests.size());
        assertTrue(delays.isEmpty());

        clock.now += 120_000L;
        cooldownHttp.code = 200;
        cooldownHttp.onCall = null;
        assertTrue(cooldown.search(RESOURCE, QUERY).isEmpty());
        assertEquals(2, cooldownHttp.requests.size());
    }

    @Test public void scheduledDelayCancellationReleasesAdmission() throws Exception {
        http.body = "{\"data\":[]}";
        CountDownLatch scheduled = new CountDownLatch(1);
        CompletableFuture<Void> pending = new CompletableFuture<>();
        BangumiMetadataProvider waiting = new BangumiMetadataProvider(http, HttpUrl.get("https://fixture.invalid/"), clock, millis -> {
            scheduled.countDown();
            return pending;
        });
        waiting.search(RESOURCE, QUERY);
        FutureTask<List<Candidate>> task = new FutureTask<>(() -> waiting.search(RESOURCE, QUERY));
        Thread worker = new Thread(task);
        worker.start();
        assertTrue(scheduled.await(5, TimeUnit.SECONDS));
        worker.interrupt();
        java.util.concurrent.ExecutionException error = assertThrows(java.util.concurrent.ExecutionException.class,
                () -> task.get(5, TimeUnit.SECONDS));
        assertTrue(error.getCause() instanceof InterruptedException);
        assertTrue(pending.isCancelled());
        clock.now += 1000;
        assertTrue(waiting.search(RESOURCE, QUERY).isEmpty());
    }

    @Test public void oversizedBodyAndCancellationFailBeforeUnboundedWork() throws Exception {
        http.body = " ".repeat(1024 * 1024 + 1);
        assertThrows(IOException.class, () -> provider.search(RESOURCE, QUERY));
        int count = http.requests.size();
        Thread.currentThread().interrupt();
        try { assertThrows(InterruptedException.class, () -> provider.search(RESOURCE, QUERY)); }
        finally { Thread.interrupted(); }
        assertEquals(count, http.requests.size());
    }

    private static void awaitWaiting(Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (thread.getState() == Thread.State.TIMED_WAITING) return;
            Thread.onSpinWait();
        }
        fail("Thread did not reach TIMED_WAITING state: " + thread.getState());
    }

    private static Identity id(String value) { return new Identity(Source.BANGUMI, MediaType.UNKNOWN, value); }
    private static final class MutableClock extends Clock {
        long now;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(now); }
        public long millis() { return now; }
    }
    private static final class Fixture implements Call.Factory {
        String body = "{}", retryAfter;
        int code = 200;
        long timeoutNanos;
        Runnable onCall;
        final List<Request> requests = new ArrayList<>();
        final okio.Timeout timeout = new okio.Timeout();

        @Override
        public Call newCall(Request request) {
            requests.add(request);
            return (Call) java.lang.reflect.Proxy.newProxyInstance(Call.class.getClassLoader(), new Class<?>[]{Call.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "request": return request;
                    case "timeout": return timeout;
                    case "execute":
                        timeoutNanos = timeout.timeoutNanos();
                        if (onCall != null) onCall.run();
                        Response.Builder result = new Response.Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(code)
                                .message("fixture")
                                .body(ResponseBody.create(body, MediaTypeJson));
                        if (retryAfter != null) result.header("Retry-After", retryAfter);
                        return result.build();
                    case "isExecuted":
                    case "isCanceled": return false;
                    case "clone": return newCall(request);
                    case "cancel": return null;
                    default: throw new UnsupportedOperationException(method.getName());
                }
            });
        }
    }
    private static final okhttp3.MediaType MediaTypeJson = okhttp3.MediaType.get("application/json");
}
