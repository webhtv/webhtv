package com.fongmi.android.tv.api;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.SubtitleSearchItem;
import com.fongmi.android.tv.impl.ApiCallback;
import com.fongmi.android.tv.bean.SubtitleSearchPage;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import okhttp3.OkHttpClient;
import okhttp3.Request;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleSearchApiTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SubtitleSearchApiTest {

    public static class TestApp extends App {
        @Override public void onCreate() { }
    }

    @Test
    public void searchBatchPrefersChineseDeduplicatesPagesAndRetainsPartialFailures() {
        Option db = new Option(Service.SUBTITLEDB, true, "");
        Option shooter = new Option(Service.SHOOTER, true, "");
        List<SubtitleApi.SearchResult> delivered = new ArrayList<>();
        SubtitleApi.SearchBatch batch = new SubtitleApi.SearchBatch(List.of(db, shooter), true, delivered::add);
        SubtitleSearchItem preferred = item(Service.SUBTITLEDB, "preferred.srt", "https://subtitles.test/same.srt");
        SubtitleSearchItem duplicate = item(Service.SUBTITLEDB, "duplicate.srt", "https://subtitles.test/same.srt");
        SubtitleSearchItem later = item(Service.SUBTITLEDB, "later.srt", "https://subtitles.test/later.srt");

        batch.onPreferredPage(SubtitleSearchPage.from(List.of(preferred), 0));
        batch.onPage(Service.SUBTITLEDB, SubtitleSearchPage.from(List.of(duplicate, later), 30));
        batch.onError(Service.SHOOTER);

        assertEquals(1, delivered.size());
        assertEquals(List.of(preferred, later), delivered.get(0).items());
        assertEquals(Integer.valueOf(30), delivered.get(0).offsets().get(Service.SUBTITLEDB));
        assertEquals(List.of(Service.SHOOTER), delivered.get(0).failedSources());
    }

    @Test
    public void staleRequestCallbackCannotDeliverIntoNewRequestOwner() {
        AtomicInteger currentId = new AtomicInteger(2);
        AtomicInteger oldDelivered = new AtomicInteger();
        AtomicInteger newDelivered = new AtomicInteger();

        ApiCallback.post(1, currentId, oldDelivered::incrementAndGet);
        ApiCallback.post(2, currentId, newDelivered::incrementAndGet);
        ShadowLooper.idleMainLooper();

        assertEquals(0, oldDelivered.get());
        assertEquals(1, newDelivered.get());
    }

    @Test
    public void assrtRetriesTemporaryFailureButNotAuthenticationOrRateLimit() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse.Builder().code(503).build());
            server.enqueue(new MockResponse.Builder().code(503).build());
            server.enqueue(new MockResponse.Builder().body("<div class=\"subitem\"><a class=\"introtitle\">Example</a><a id=\"downsubbtn\" onclick=\"location.href='/download/1/Example.zip'\"></a></div>").build());
            SubtitleApi api = new SubtitleApi(localClient(server));
            CountDownLatch done = new CountDownLatch(1);
            AtomicInteger resultItems = new AtomicInteger();
            api.search(List.of(new Option(Service.ASSRT, true, "local-test-token")), new SubtitleQuery("Example", "", ""), Map.of(), result -> {
                resultItems.set(result.items().size());
                done.countDown();
            });
            awaitCallback(done);
            assertEquals(3, server.getRequestCount());
            assertEquals(1, resultItems.get());
            api.cancel();
        }

        for (int code : new int[]{401, 429}) {
            try (MockWebServer server = new MockWebServer()) {
                server.start();
                server.enqueue(new MockResponse.Builder().code(code).build());
                SubtitleApi api = new SubtitleApi(localClient(server));
                CountDownLatch done = new CountDownLatch(1);
                api.search(List.of(new Option(Service.ASSRT, true, "local-test-token")), new SubtitleQuery("Example", "", ""), Map.of(), result -> done.countDown());
                awaitCallback(done);
                assertEquals(1, server.getRequestCount());
                api.cancel();
            }
        }
    }

    @Test
    public void subSourceDoesNotAutomaticallyFollowRedirects() throws Exception {
        try (MockWebServer server = new MockWebServer(); MockWebServer target = new MockWebServer()) {
            server.start();
            target.start();
            server.enqueue(new MockResponse.Builder().code(302).addHeader("Location", target.url("/redirected").toString()).build());
            SubtitleApi api = new SubtitleApi(localClient(server));
            CountDownLatch done = new CountDownLatch(1);
            api.search(List.of(new Option(Service.SUBSOURCE, true, "local-test-token")), new SubtitleQuery("Example", "", ""), Map.of(), result -> done.countDown());
            awaitCallback(done);
            assertEquals(1, server.getRequestCount());
            assertEquals(0, target.getRequestCount());
            api.cancel();
        }
    }

    private static OkHttpClient localClient(MockWebServer server) {
        return new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            okhttp3.Response response = chain.proceed(request.newBuilder().url(server.url(request.url().encodedPath())).build());
            return response.newBuilder().request(request).build();
        }).build();
    }

    private static void awaitCallback(CountDownLatch callback) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (callback.getCount() != 0 && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper();
            TimeUnit.MILLISECONDS.sleep(5);
        }
        ShadowLooper.idleMainLooper();
        assertEquals(0L, callback.getCount());
    }

    private static SubtitleSearchItem item(Service service, String name, String url) {
        return SubtitleSearchItem.result(service, 0, name, url, "zh");
    }
}
