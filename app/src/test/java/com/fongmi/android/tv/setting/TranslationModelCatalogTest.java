package com.fongmi.android.tv.setting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.github.catvod.Init;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, application = TranslationModelCatalogTest.TestApp.class)
public class TranslationModelCatalogTest {

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    @Before
    public void setUp() {
        App.get().getSharedPreferences("subtitle_translation_models", android.content.Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test
    public void discoversOnlyTextModelsFromOpenAiCompatibleEndpoint() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().body("""
                    {"data":[{"id":"gpt-4.1-mini"},{"id":"gpt-4o-mini"},{"id":"gpt-4o-realtime-preview"},{"id":"whisper-1"},{"id":"gpt-image-1"},{"id":"text-embedding-3-small"},{"id":"gpt-4.1-codex"},{"id":"gpt-4o-search-preview"}]}
                    """).build());
            server.start();

            List<String> models = TranslationModelSource.fetch(rewriteTo(server), openAi());
            assertEquals(List.of("gpt-4.1-mini", "gpt-4o-mini"), models);
            RecordedRequest request = server.takeRequest();
            assertEquals("/v1/models", request.getUrl().encodedPath());
            assertEquals("Bearer test-key", request.getHeaders().get("Authorization"));
        }
    }

    @Test
    public void rejectsRedirectsAndNon443Ports() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().code(302).addHeader("Location", "/redirected").build());
            server.enqueue(new MockResponse.Builder().body("{}").build());
            server.start();
            try {
                TranslationModelSource.fetch(rewriteTo(server), openAi());
                throw new AssertionError("redirect response accepted");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("redirect"));
            }
            try {
                TranslationModelSource.fetch(rewriteTo(server), new Config(Service.OPENAI, "https://api.openai.com:8443/v1", "test-key", ""));
                throw new AssertionError("non-443 HTTPS port accepted");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("443"));
            }
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test
    public void discoversPagedGeminiAndCloudflareTextModels() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().body("""
                    {"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},{"name":"models/gemini-2.5-flash-tts","supportedGenerationMethods":["generateContent"]},{"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"page-2"}
                    """).build());
            server.enqueue(new MockResponse.Builder().body("""
                    {"models":[{"name":"models/gemini-2.5-flash-lite","supportedGenerationMethods":["generateContent"]},{"name":"models/gemini-2.5-live","supportedGenerationMethods":["generateContent"]}]}
                    """).build());
            server.enqueue(new MockResponse.Builder().body("""
                    {"success":true,"data":[{"id":"@cf/google/gemma-3-12b-it","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"supported_features":["response_format"]},{"id":"@cf/openai/whisper","architecture":{"input_modalities":["audio"],"output_modalities":["text"]},"supported_features":["response_format"]}]}
                    """).build());
            server.start();

            Config gemini = new Config(Service.GEMINI, "", "gem-key", "");
            List<String> geminiModels = TranslationModelSource.fetch(rewriteTo(server), gemini);
            assertEquals(List.of("gemini-2.5-flash", "gemini-2.5-flash-lite"), geminiModels);
            RecordedRequest firstGemini = server.takeRequest();
            RecordedRequest secondGemini = server.takeRequest();
            assertEquals("gem-key", firstGemini.getHeaders().get("x-goog-api-key"));
            assertEquals("page-2", secondGemini.getUrl().queryParameter("pageToken"));

            Config cloudflare = new Config(Service.CLOUDFLARE, "0123456789abcdef0123456789abcdef", "cf-key", "");
            List<String> cfModels = TranslationModelSource.fetch(rewriteTo(server), cloudflare);
            assertEquals(List.of("@cf/google/gemma-3-12b-it"), cfModels);
            RecordedRequest cfReq = server.takeRequest();
            assertEquals("/client/v4/accounts/0123456789abcdef0123456789abcdef/ai/models/search", cfReq.getUrl().encodedPath());
            assertEquals("Bearer cf-key", cfReq.getHeaders().get("Authorization"));
        }
    }

    @Test
    public void rejectsBodiesOver512Kib() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            String body = "{\"data\":[],\"padding\":\"" + "x".repeat(512 * 1024) + "\"}";
            server.enqueue(new MockResponse.Builder().chunkedBody(body, 8192).build());
            server.start();
            try {
                TranslationModelSource.fetch(rewriteTo(server), openAi());
                throw new AssertionError("oversized model response accepted");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("large"));
            }
        }
    }

    @Test
    public void refusesNonHttpsModelDiscoveryBeforeCallingTransport() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            try {
                TranslationModelSource.fetch(rewriteTo(server), new Config(Service.OPENAI, "http://api.openai.com/v1", "test-key", ""));
                throw new AssertionError("HTTP model endpoint accepted");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("HTTPS"));
            }
            assertEquals(0, server.getRequestCount());
        }
    }

    @Test
    public void cacheRefreshesAfter24HoursAndRetriesFailuresAfter15Minutes() throws Exception {
        AtomicLong now = new AtomicLong(1_000_000L);
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().body("{\"data\":[{\"id\":\"gpt-catalog-first\"}]}").build());
            server.enqueue(new MockResponse.Builder().code(503).body("retry").build());
            server.enqueue(new MockResponse.Builder().body("{\"data\":[{\"id\":\"gpt-catalog-second\"}]}").build());
            server.start();
            Call.Factory calls = rewriteTo(server);
            Config config = openAi();
            TranslationModelCatalog catalog = new TranslationModelCatalog(calls, Runnable::run, now::get);

            catalog.requestRefresh(config, null);
            assertEquals(1, server.getRequestCount());
            assertTrue(catalog.models(config).contains("gpt-catalog-first"));

            assertEquals(Service.OPENAI.getModels(), catalog.models(new Config(Service.OPENAI, "", "other-key", "")));
            catalog = new TranslationModelCatalog(calls, Runnable::run, now::get);
            assertTrue(catalog.models(config).contains("gpt-catalog-first"));

            now.addAndGet(TimeUnit.HOURS.toMillis(24) - 1);
            catalog.requestRefresh(config, null);
            assertEquals(1, server.getRequestCount());

            now.incrementAndGet();
            catalog.requestRefresh(config, null);
            assertEquals(2, server.getRequestCount());
            catalog = new TranslationModelCatalog(calls, Runnable::run, now::get);
            assertTrue(catalog.models(config).contains("gpt-catalog-first"));

            now.addAndGet(TimeUnit.MINUTES.toMillis(15) - 1);
            catalog.requestRefresh(config, null);
            assertEquals(2, server.getRequestCount());

            now.incrementAndGet();
            catalog.requestRefresh(config, null);
            assertEquals(3, server.getRequestCount());
            assertEquals("gpt-catalog-second", catalog.models(config).get(0));
        }
    }

    @Test
    public void coalescesInFlightRefreshesAndNotifiesBothSubscribers() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().body("{\"data\":[{\"id\":\"gpt-unique\"}]}").build());
            server.start();
            var queue = new java.util.ArrayDeque<Runnable>();
            var catalog = new TranslationModelCatalog(rewriteTo(server), queue::add, System::currentTimeMillis);
            AtomicLong changes = new AtomicLong();
            catalog.requestRefresh(openAi(), changes::incrementAndGet);
            catalog.requestRefresh(openAi(), changes::incrementAndGet);
            assertEquals(1, queue.size());
            queue.remove().run();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertEquals(2, changes.get());
            assertEquals(1, server.getRequestCount());
            assertEquals("gpt-unique", catalog.models(openAi()).get(0));
        }
    }

    private static Config openAi() {
        return new Config(Service.OPENAI, "https://api.openai.com/v1", "test-key", "");
    }

    private static Call.Factory rewriteTo(MockWebServer server) {
        return new OkHttpClient.Builder().addInterceptor(chain -> {
            Request original = chain.request();
            String target = original.url().encodedPath() + (original.url().encodedQuery() == null ? "" : "?" + original.url().encodedQuery());
            Request local = original.newBuilder().url(server.url(target)).build();
            return chain.proceed(local);
        }).build();
    }
}
