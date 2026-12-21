package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import org.junit.Test;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import static org.junit.Assert.*;

public class SubtitleTranslationApiTest {

    private static OkHttpClient localOnly(MockWebServer server) {
        return new OkHttpClient.Builder().addInterceptor(chain -> {
            HttpUrl target = chain.request().url().newBuilder().scheme("http").host(server.getHostName()).port(server.getPort()).build();
            return chain.proceed(chain.request().newBuilder().url(target).build());
        }).build();
    }

    @Test
    public void openAiChatAndResponsesSupportJsonAndBlockRedirectsWithoutLeakingSecret() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("{\"choices\":[{\"message\":{\"content\":\"{\\\"1\\\":\\\"你好\\\"}\"}}]}"));
            server.enqueue(new MockResponse().setBody("{\"output_text\":\"{\\\"1\\\":\\\"世界\\\"}\"}"));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "/elsewhere"));
            server.enqueue(new MockResponse().setResponseCode(500).setBody("server exploded with api-secret-token and SensitiveCue"));

            SubtitleTranslationApi api = new SubtitleTranslationApi(localOnly(server));
            Config chatCfg = new Config(Service.OPENAI, server.url("/v1").toString(), "api-secret-token", "gpt-4o-mini");
            Config respCfg = new Config(Service.OPENAI, server.url("/v1/responses").toString(), "api-secret-token", "gpt-4o-mini");

            assertEquals(List.of("你好"), api.translate(chatCfg, List.of("Hello"), "zh-CN", new TranslationCancellation()));
            assertEquals(List.of("世界"), api.translate(respCfg, List.of("World"), "zh-CN", new TranslationCancellation()));
            assertThrows(IOException.class, () -> api.translate(chatCfg, List.of("Redirect"), "zh-CN", new TranslationCancellation()));
            IOException error = assertThrows(IOException.class, () -> api.translate(chatCfg, List.of("SensitiveCue"), "zh-CN", new TranslationCancellation()));
            assertFalse(error.getMessage().contains("api-secret-token"));
            assertFalse(error.getMessage().contains("SensitiveCue"));

            assertEquals(4, server.getRequestCount());
            RecordedRequest r1 = server.takeRequest(1, TimeUnit.SECONDS);
            RecordedRequest r2 = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("/v1/chat/completions", r1.getPath());
            assertEquals("Bearer api-secret-token", r1.getHeader("Authorization"));
            assertEquals("/v1/responses", r2.getPath());
        }
    }

    @Test
    public void deepSeekDoubaoAndIndexTranslateSendLowLatencyReasoningFlags() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            String ok = "{\"choices\":[{\"message\":{\"content\":\"{\\\"1\\\":\\\"你好\\\"}\"}}]}";
            server.enqueue(new MockResponse().setBody(ok));
            server.enqueue(new MockResponse().setBody(ok));
            server.enqueue(new MockResponse().setBody(ok));
            SubtitleTranslationApi api = new SubtitleTranslationApi(localOnly(server));

            api.translate(new Config(Service.DEEPSEEK, server.url("/v1").toString(), "k1", "deepseek-chat"), List.of("Hi"), "zh-CN", new TranslationCancellation());
            api.translate(new Config(Service.DOUBAO, server.url("/api/v3").toString(), "k2", "doubao-1-5-lite-32k-250115"), List.of("Hi"), "zh-CN", new TranslationCancellation());
            api.translate(new Config(Service.INDEX_TRANSLATE, server.url("/v1").toString(), "", "Index-Translate-35B-A3B"), List.of("Hi"), "zh-CN", new TranslationCancellation());

            assertTrue(server.takeRequest(1, TimeUnit.SECONDS).getBody().readUtf8().contains("\"thinking\":{\"type\":\"disabled\"}"));
            assertTrue(server.takeRequest(1, TimeUnit.SECONDS).getBody().readUtf8().contains("\"thinking\":{\"type\":\"disabled\"}"));
            assertTrue(server.takeRequest(1, TimeUnit.SECONDS).getBody().readUtf8().contains("\"enable_thinking\":false"));
        }
    }

    @Test
    public void myMemoryEnforces500ByteLimitAndDetectsQuotaFinishedAnd429() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("{\"responseStatus\":200,\"responseData\":{\"translatedText\":\"你好\"}}"));
            server.enqueue(new MockResponse().setBody("{\"quotaFinished\":true,\"responseStatus\":200,\"responseData\":{\"translatedText\":\"x\"}}"));
            server.enqueue(new MockResponse().setResponseCode(429).setHeader("Retry-After", "2"));
            PublicSubtitleTranslationApi api = new PublicSubtitleTranslationApi(localOnly(server));
            Config config = new Config(Service.MYMEMORY, server.url("/get").toString(), "", "");

            assertThrows(SubtitleTranslationProvider.PayloadTooLarge.class,
                    () -> api.translate(config, List.of("a".repeat(501)), "zh-CN", new TranslationCancellation()));
            assertEquals(0, server.getRequestCount());
            assertEquals(List.of("你好"), api.translate(config, List.of("Hello"), "zh-CN", new TranslationCancellation()));
            assertThrows(SubtitleTranslationProvider.RateLimited.class,
                    () -> api.translate(config, List.of("Hello"), "zh-CN", new TranslationCancellation()));
            SubtitleTranslationProvider.RateLimited rl = assertThrows(SubtitleTranslationProvider.RateLimited.class,
                    () -> api.translate(config, List.of("Hello"), "zh-CN", new TranslationCancellation()));
            assertEquals(2000L, rl.retryAfterMillis);
        }
    }

    @Test
    public void googleGtxJoinsMultiSentenceSegmentsAndDetectsSorryRedirect() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("[[[\"你好，\",\"Hello, \",null,null,1],[\"世界！\",\"world!\",null,null,1]],null,\"en\"]"));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "https://www.google.com/sorry/index?continue=x"));
            PublicSubtitleTranslationApi api = new PublicSubtitleTranslationApi(localOnly(server));
            Config config = new Config(Service.GOOGLE_GTX, server.url("/translate_a/single").toString(), "", "");

            assertEquals(List.of("你好，世界！"), api.translate(config, List.of("Hello, world!"), "zh-CN", new TranslationCancellation()));
            assertThrows(SubtitleTranslationProvider.RateLimited.class,
                    () -> api.translate(config, List.of("Blocked"), "zh-CN", new TranslationCancellation()));
            assertEquals(2, server.getRequestCount());
        }
    }

    @Test
    public void deepLUsesAuthHeaderMapsTargetLangAndEnforces16BatchAnd128KiB() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("{\"translations\":[{\"text\":\"你好\"},{\"text\":\"世界\"}]}"));
            SubtitleTranslationApi api = new SubtitleTranslationApi(localOnly(server));
            Config config = new Config(Service.DEEPL, server.url("/v2/translate").toString(), "deepl-key:fx", "");
            assertEquals(16, api.batchSize(config));

            assertThrows(SubtitleTranslationProvider.PayloadTooLarge.class,
                    () -> api.translate(config, Collections.nCopies(17, "x"), "zh-CN", new TranslationCancellation()));
            assertThrows(SubtitleTranslationProvider.PayloadTooLarge.class,
                    () -> api.translate(config, List.of("a".repeat(129 * 1024)), "zh-CN", new TranslationCancellation()));
            assertEquals(0, server.getRequestCount());

            assertEquals(List.of("你好", "世界"), api.translate(config, List.of("Hello", "World"), "zh-CN", new TranslationCancellation()));
            RecordedRequest req = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("DeepL-Auth-Key deepl-key:fx", req.getHeader("Authorization"));
            assertTrue(req.getBody().readUtf8().contains("\"target_lang\":\"ZH-HANS\""));
        }
    }

    @Test
    public void geminiUsesThinkingBudgetZeroSupportsInteractionsAndParsesRetryInfo() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("{\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"ignore\"},{\"text\":\"{\\\"1\\\":\\\"你好\\\"}\"}]}}]}"));
            server.enqueue(new MockResponse().setBody("{\"outputs\":[{\"type\":\"text\",\"text\":\"{\\\"1\\\":\\\"交互\\\"}\"}]}"));
            server.enqueue(new MockResponse().setResponseCode(429).setBody("{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"2.5s\"}]}}"));
            SubtitleTranslationApi api = new SubtitleTranslationApi(localOnly(server));
            Config v1beta = new Config(Service.GEMINI, server.url("/v1beta").toString(), "gem-key", "gemini-2.5-flash-lite");
            Config interactions = new Config(Service.GEMINI, server.url("/v1beta/interactions").toString(), "gem-key", "gemini-2.5-flash-lite");

            assertEquals(8, api.batchSize(v1beta));
            assertThrows(SubtitleTranslationProvider.PayloadTooLarge.class,
                    () -> api.translate(v1beta, Collections.nCopies(9, "x"), "zh-CN", new TranslationCancellation()));

            assertEquals(List.of("你好"), api.translate(v1beta, List.of("Hello"), "zh-CN", new TranslationCancellation()));
            assertEquals(List.of("交互"), api.translate(interactions, List.of("Inter"), "zh-CN", new TranslationCancellation()));
            SubtitleTranslationProvider.RateLimited rl = assertThrows(SubtitleTranslationProvider.RateLimited.class,
                    () -> api.translate(v1beta, List.of("Retry"), "zh-CN", new TranslationCancellation()));
            assertEquals(2500L, rl.retryAfterMillis);

            RecordedRequest r1 = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("/v1beta/models/gemini-2.5-flash-lite:generateContent", r1.getPath());
            assertEquals("gem-key", r1.getHeader("x-goog-api-key"));
            assertTrue(r1.getBody().readUtf8().contains("\"thinkingBudget\":0"));
        }
    }

    @Test
    public void claudeAndCloudflareAndCustomValidateProtocolsStrictly() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("{\"content\":[{\"type\":\"thinking\",\"thinking\":\"skip\"},{\"type\":\"text\",\"text\":\"{\\\"1\\\":\\\"克劳德\\\"}\"}]}"));
            server.enqueue(new MockResponse().setBody("{\"success\":true,\"result\":{\"translated_text\":\"云端\"}}"));
            server.enqueue(new MockResponse().setBody("{\"segments\":[{\"id\":\"2\",\"text\":\"第二\"},{\"id\":\"1\",\"text\":\"第一\"}]}"));
            server.enqueue(new MockResponse().setBody("{\"segments\":[{\"id\":\"1\",\"text\":\"重复\"},{\"id\":\"1\",\"text\":\"重复\"}]}"));
            server.enqueue(new MockResponse().setBody("{\"segments\":[{\"id\":\"1\",\"text\":\" \"}]}"));

            SubtitleTranslationApi api = new SubtitleTranslationApi(localOnly(server));
            CustomSubtitleTranslation custom = new CustomSubtitleTranslation(localOnly(server));

            Config claudeCfg = new Config(Service.CLAUDE, server.url("/v1").toString(), "sk-ant", "claude-haiku-4-5");
            assertEquals(List.of("克劳德"), api.translate(claudeCfg, List.of("Claude"), "zh-CN", new TranslationCancellation()));
            RecordedRequest rClaude = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("/v1/messages", rClaude.getPath());
            assertEquals("sk-ant", rClaude.getHeader("x-api-key"));
            assertEquals("2023-06-01", rClaude.getHeader("anthropic-version"));

            Config cfCfg = new Config(Service.CLOUDFLARE, "0123456789abcdef0123456789abcdef", "cf-token", "@cf/meta/m2m100-1.2b");
            assertEquals(List.of("云端"), api.translate(cfCfg, List.of("Cloud"), "zh-CN", new TranslationCancellation()));
            RecordedRequest rCf = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("/client/v4/accounts/0123456789abcdef0123456789abcdef/ai/run/@cf/meta/m2m100-1.2b", rCf.getPath());
            assertEquals("Bearer cf-token", rCf.getHeader("Authorization"));

            Config customCfg = new Config(Service.CUSTOM, server.url("/").toString(), "custom-key", "");
            assertEquals(List.of("第一", "第二"), custom.translate(customCfg, List.of("One", "Two"), "zh-CN", new TranslationCancellation()));
            RecordedRequest rCustom = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("/v1/translate", rCustom.getPath());
            assertEquals("Bearer custom-key", rCustom.getHeader("Authorization"));

            assertThrows(IOException.class, () -> custom.translate(customCfg, List.of("A", "B"), "zh-CN", new TranslationCancellation()));
            assertThrows(IOException.class, () -> custom.translate(customCfg, List.of("A"), "zh-CN", new TranslationCancellation()));
        }
    }

    @Test
    public void googleSorryQueryAndCloudflareLlmUseTheirOwnRoutes() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            SubtitleTranslationApi api = new SubtitleTranslationApi(localOnly(server));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "https://www.google.com/sorry?continue=y"));
            PublicSubtitleTranslationApi gtx = new PublicSubtitleTranslationApi(localOnly(server));
            Config gtxCfg = new Config(Service.GOOGLE_GTX, server.url("/translate_a/single").toString(), "", "");
            assertThrows(SubtitleTranslationProvider.RateLimited.class,
                    () -> gtx.translate(gtxCfg, List.of("QuerySorry"), "zh-CN", new TranslationCancellation()));

            server.enqueue(new MockResponse().setBody("{\"success\":true,\"result\":{\"response\":\"{\\\"1\\\":\\\"星辰\\\"}\"}}"));
            Config cfLlm = new Config(Service.CLOUDFLARE, "0123456789abcdef0123456789abcdef", "cf-token", "@cf/google/gemma-3-12b-it");
            assertEquals(8, api.batchSize(cfLlm));
            assertEquals(List.of("星辰"), api.translate(cfLlm, List.of("Stars"), "zh-CN", new TranslationCancellation()));
            RecordedRequest gtxRequest = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("/translate_a/single?client=gtx&sl=auto&tl=zh-CN&dt=t&q=QuerySorry", gtxRequest.getPath());
            RecordedRequest cfRequest = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("/client/v4/accounts/0123456789abcdef0123456789abcdef/ai/run/@cf/google/gemma-3-12b-it", cfRequest.getPath());
        }
    }
}
