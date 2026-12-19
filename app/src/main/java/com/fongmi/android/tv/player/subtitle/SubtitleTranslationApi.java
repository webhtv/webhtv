package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class SubtitleTranslationApi implements SubtitleTranslationProvider {
    static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    static final int MAX_DEEPL_BYTES = 128 * 1024;
    static final int MAX_REQUEST_BYTES = 512 * 1024;
    static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final long DEFAULT_TIMEOUT_MS = 15_000L;
    private static final String SYSTEM_PROMPT = "Translate each subtitle cue accurately. Return only a strict JSON object with the exact same numeric keys and non-empty translated string values.";

    final OkHttpClient client;

    static OkHttpClient defaultClient() {
        return new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build();
    }

    public SubtitleTranslationApi() {
        this(defaultClient());
    }

    SubtitleTranslationApi(OkHttpClient client) {
        this.client = client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build();
    }

    @Override
    public int batchSize(Config config) {
        return SubtitleTranslationServices.batchSize(config);
    }

    @Override
    public List<String> translate(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        if (texts == null || texts.isEmpty()) return List.of();
        if (config == null || config.service() == null) throw new IOException("Missing translation service");
        cancellation.check();
        return switch (config.service()) {
            case MYMEMORY, GOOGLE_GTX -> new PublicSubtitleTranslationApi(client).translate(config, texts, language, cancellation);
            case DEEPL -> deepL(config, texts, language, cancellation);
            case GEMINI -> gemini(config, texts, language, cancellation);
            case OPENAI, DEEPSEEK, DOUBAO, INDEX_TRANSLATE -> openAiCompatible(config, texts, language, cancellation);
            case CLAUDE -> claude(config, texts, language, cancellation);
            case CLOUDFLARE -> cloudflare(config, texts, language, cancellation);
            case CUSTOM -> new CustomSubtitleTranslation(client).translate(config, texts, language, cancellation);
        };
    }

    private List<String> deepL(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        if (texts.size() > 16) throw new PayloadTooLarge();
        JsonObject payload = new JsonObject();
        JsonArray array = new JsonArray();
        for (String text : texts) array.add(text);
        payload.add("text", array);
        payload.addProperty("target_lang", mapDeepLLanguage(language));
        byte[] encoded = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_DEEPL_BYTES) throw new PayloadTooLarge();
        HttpUrl url = deepLUrl(operationUrl(config));
        Request.Builder request = new Request.Builder().url(url).post(RequestBody.create(encoded, JSON));
        JsonObject response = executeJson(request, config, cancellation);
        JsonArray translations = response.has("translations") && response.get("translations").isJsonArray()
                ? response.getAsJsonArray("translations") : null;
        if (translations == null || translations.size() != texts.size()) throw invalid();
        List<String> result = new ArrayList<>(texts.size());
        for (JsonElement value : translations) {
            if (!value.isJsonObject()) throw invalid();
            result.add(nonBlank(value.getAsJsonObject().get("text")));
        }
        return result;
    }

    private List<String> gemini(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        if (texts.size() > 8) throw new PayloadTooLarge();
        HttpUrl url = geminiUrl(config);
        JsonObject payload;
        if (url.encodedPath().endsWith("/interactions")) {
            payload = new JsonObject();
            payload.addProperty("model", config.getModel());
            payload.addProperty("input", prompt(texts, language));
            JsonObject genConfig = new JsonObject();
            genConfig.addProperty("thinking_level", "minimal");
            payload.add("generation_config", genConfig);
        } else {
            payload = new JsonObject();
            JsonObject systemInstruction = new JsonObject();
            JsonArray sysParts = new JsonArray();
            JsonObject sysPart = new JsonObject();
            sysPart.addProperty("text", SYSTEM_PROMPT);
            sysParts.add(sysPart);
            systemInstruction.add("parts", sysParts);
            payload.add("systemInstruction", systemInstruction);

            JsonArray contents = new JsonArray();
            JsonObject content = new JsonObject();
            content.addProperty("role", "user");
            JsonArray parts = new JsonArray();
            JsonObject part = new JsonObject();
            part.addProperty("text", prompt(texts, language));
            parts.add(part);
            content.add("parts", parts);
            contents.add(content);
            payload.add("contents", contents);

            JsonObject generation = new JsonObject();
            generation.addProperty("temperature", 0);
            generation.addProperty("responseMimeType", "application/json");
            JsonObject thinking = new JsonObject();
            thinking.addProperty("thinkingBudget", 0);
            generation.add("thinkingConfig", thinking);
            payload.add("generationConfig", generation);
        }
        JsonObject response = executeJson(new Request.Builder().url(url).post(body(payload)), config, cancellation);
        return NumberedSubtitleTranslations.decode(geminiText(response), texts.size());
    }

    private List<String> openAiCompatible(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        HttpUrl baseUrl = operationUrl(config);
        boolean responses = baseUrl.encodedPath().endsWith("/responses");
        JsonObject payload;
        HttpUrl url;
        if (responses) {
            payload = new JsonObject();
            payload.addProperty("model", config.getModel());
            payload.addProperty("instructions", SYSTEM_PROMPT);
            payload.addProperty("input", prompt(texts, language));
            JsonObject textObj = new JsonObject();
            JsonObject format = new JsonObject();
            format.addProperty("type", "json_object");
            textObj.add("format", format);
            payload.add("text", textObj);
            applyReasoning(payload, config, baseUrl, true);
            url = baseUrl;
        } else {
            payload = chatPayload(config, texts, language);
            applyReasoning(payload, config, baseUrl, false);
            url = appendPath(baseUrl, "/chat/completions");
        }
        JsonObject response = executeJson(new Request.Builder().url(url).post(body(payload)), config, cancellation);
        String output = responses ? responseText(response) : chatText(response);
        return NumberedSubtitleTranslations.decode(output, texts.size());
    }

    private static void applyReasoning(JsonObject payload, Config config, HttpUrl url, boolean responses) {
        String model = config.getModel().toLowerCase(Locale.ROOT);
        if (config.service() == Service.DOUBAO) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "disabled");
            payload.add("thinking", thinking);
            payload.addProperty("temperature", 0);
        } else if (config.service() == Service.DEEPSEEK) {
            if (!model.contains("reasoner")) {
                payload.addProperty("temperature", 0);
            }
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "disabled");
            payload.add("thinking", thinking);
        } else if (config.service() == Service.INDEX_TRANSLATE) {
            payload.addProperty("enable_thinking", false);
            payload.addProperty("temperature", 0);
        } else if (config.service() == Service.OPENAI && Config.isOfficialOpenAi(url)
                && (model.startsWith("gpt-5") || model.startsWith("o1") || model.startsWith("o3") || model.startsWith("o4"))) {
            String effort = (model.startsWith("gpt-5.1") || model.startsWith("gpt-5.2")) ? "none"
                    : model.startsWith("gpt-5") ? "minimal" : "low";
            if (responses) {
                JsonObject reasoning = new JsonObject();
                reasoning.addProperty("effort", effort);
                payload.add("reasoning", reasoning);
            } else {
                payload.addProperty("reasoning_effort", effort);
            }
        } else {
            payload.addProperty("temperature", 0);
        }
    }

    private List<String> claude(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        JsonObject payload = new JsonObject();
        payload.addProperty("model", config.getModel());
        payload.addProperty("max_tokens", 4096);
        payload.addProperty("temperature", 0);
        payload.addProperty("system", SYSTEM_PROMPT);
        JsonArray messages = new JsonArray();
        JsonObject message = new JsonObject();
        message.addProperty("role", "user");
        message.addProperty("content", prompt(texts, language));
        messages.add(message);
        payload.add("messages", messages);
        HttpUrl url = appendPath(operationUrl(config), "/messages");
        Request.Builder request = new Request.Builder()
                .url(url)
                .header("anthropic-version", "2023-06-01")
                .post(body(payload));
        JsonObject response = executeJson(request, config, cancellation);
        return NumberedSubtitleTranslations.decode(contentText(response), texts.size());
    }

    private List<String> cloudflare(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        String model = config.getModel();
        if (model.trim().isEmpty()) model = "@cf/meta/m2m100-1.2b";
        boolean machineTranslation = model.toLowerCase(Locale.ROOT).contains("m2m100");
        HttpUrl url = cloudflareUrl(operationUrl(config), model);
        JsonObject payload;
        if (machineTranslation) {
            if (texts.size() != 1) throw new PayloadTooLarge();
            payload = new JsonObject();
            payload.addProperty("text", texts.get(0));
            payload.addProperty("target_lang", mapCloudflareLanguage(language));
        } else {
            payload = chatPayload(config, texts, language);
            payload.remove("model");
            payload.remove("response_format");
        }
        JsonObject response = executeJson(new Request.Builder().url(url).post(body(payload)), config, cancellation);
        if (response.has("success") && response.get("success").isJsonPrimitive() && !response.get("success").getAsBoolean()) {
            throw new IOException("Translation service request failed");
        }
        JsonObject result = response.has("result") && response.get("result").isJsonObject()
                ? response.getAsJsonObject("result") : response;
        if (machineTranslation) {
            JsonElement candidate = result.has("translated_text") ? result.get("translated_text")
                    : result.has("response") ? result.get("response") : result.get("text");
            return List.of(nonBlank(candidate));
        }
        if (result.has("choices") && result.get("choices").isJsonArray()) {
            return NumberedSubtitleTranslations.decode(chatText(result), texts.size());
        }
        JsonElement candidate = result.has("response") ? result.get("response") : result.get("text");
        return NumberedSubtitleTranslations.decode(nonBlank(candidate), texts.size());
    }

    private static HttpUrl cloudflareUrl(HttpUrl baseUrl, String model) {
        String path = baseUrl.encodedPath().replaceAll("/+$", "");
        if (path.contains("/ai/run/") && !path.endsWith("/ai/run")) return baseUrl;
        HttpUrl.Builder builder = baseUrl.newBuilder().encodedPath(path.endsWith("/ai/run") ? path : path + "/ai/run");
        for (String segment : model.split("/")) {
            if (!segment.isEmpty()) builder.addPathSegment(segment);
        }
        return builder.build();
    }

    private JsonObject chatPayload(Config config, List<String> texts, String language) {
        JsonObject payload = new JsonObject();
        payload.addProperty("model", config.getModel());
        JsonArray messages = new JsonArray();
        JsonObject system = new JsonObject();
        system.addProperty("role", "system");
        system.addProperty("content", SYSTEM_PROMPT);
        messages.add(system);
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        user.addProperty("content", prompt(texts, language));
        messages.add(user);
        payload.add("messages", messages);
        JsonObject format = new JsonObject();
        format.addProperty("type", "json_object");
        payload.add("response_format", format);
        return payload;
    }

    private String prompt(List<String> texts, String language) {
        return "Target language: " + language + "\nInput:\n" + NumberedSubtitleTranslations.encode(texts);
    }

    private String geminiText(JsonObject body) throws IOException {
        if (body.has("outputs") && body.get("outputs").isJsonArray()) {
            StringBuilder text = new StringBuilder();
            for (JsonElement element : body.getAsJsonArray("outputs")) {
                if (!element.isJsonObject()) continue;
                JsonObject output = element.getAsJsonObject();
                if (output.has("type") && output.get("type").isJsonPrimitive()
                        && !"text".equals(output.get("type").getAsString())) continue;
                if (output.has("text") && output.get("text").isJsonPrimitive() && output.get("text").getAsJsonPrimitive().isString()) {
                    text.append(output.get("text").getAsString());
                }
            }
            if (text.length() > 0 && !text.toString().trim().isEmpty()) return text.toString();
        }
        JsonArray candidates = body.has("candidates") && body.get("candidates").isJsonArray()
                ? body.getAsJsonArray("candidates") : null;
        if (candidates == null || candidates.size() == 0 || !candidates.get(0).isJsonObject()) throw invalid();
        JsonObject content = candidates.get(0).getAsJsonObject().getAsJsonObject("content");
        return partsText(content);
    }

    private String chatText(JsonObject body) throws IOException {
        JsonArray choices = body.has("choices") && body.get("choices").isJsonArray()
                ? body.getAsJsonArray("choices") : null;
        if (choices == null || choices.size() == 0 || !choices.get(0).isJsonObject()) throw invalid();
        JsonObject message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
        if (message == null || !message.has("content")) throw invalid();
        JsonElement content = message.get("content");
        if (content.isJsonPrimitive()) return nonBlank(content);
        return contentText(message);
    }

    private String responseText(JsonObject body) throws IOException {
        if (body.has("output_text")) return nonBlank(body.get("output_text"));
        if (body.has("output") && body.get("output").isJsonArray()) {
            StringBuilder combined = new StringBuilder();
            for (JsonElement output : body.getAsJsonArray("output")) {
                if (!output.isJsonObject()) continue;
                JsonObject item = output.getAsJsonObject();
                if (item.has("content")) {
                    try { combined.append(contentText(item)); } catch (IOException ignored) {}
                }
            }
            if (combined.length() > 0 && !combined.toString().trim().isEmpty()) return combined.toString();
        }
        throw invalid();
    }

    private String contentText(JsonObject body) throws IOException {
        if (body == null || !body.has("content")) throw invalid();
        JsonElement content = body.get("content");
        if (content.isJsonPrimitive()) return nonBlank(content);
        if (content.isJsonArray()) {
            StringBuilder result = new StringBuilder();
            for (JsonElement item : content.getAsJsonArray()) {
                if (!item.isJsonObject()) continue;
                JsonObject obj = item.getAsJsonObject();
                if (obj.has("type") && obj.get("type").isJsonPrimitive()) {
                    String type = obj.get("type").getAsString();
                    if (!"text".equals(type) && !"output_text".equals(type)) continue;
                }
                if (obj.has("text") && obj.get("text").isJsonPrimitive() && obj.get("text").getAsJsonPrimitive().isString()) {
                    result.append(obj.get("text").getAsString());
                }
            }
            if (result.length() > 0 && !result.toString().trim().isEmpty()) return result.toString();
        }
        throw invalid();
    }

    private String partsText(JsonObject body) throws IOException {
        if (body == null || !body.has("parts") || !body.get("parts").isJsonArray()) throw invalid();
        StringBuilder result = new StringBuilder();
        for (JsonElement part : body.getAsJsonArray("parts")) {
            if (!part.isJsonObject()) continue;
            JsonObject obj = part.getAsJsonObject();
            if (obj.has("thought") && obj.get("thought").isJsonPrimitive() && obj.get("thought").getAsBoolean()) continue;
            if (obj.has("text") && obj.get("text").isJsonPrimitive() && obj.get("text").getAsJsonPrimitive().isString()) {
                result.append(obj.get("text").getAsString());
            }
        }
        if (result.length() == 0 || result.toString().trim().isEmpty()) throw invalid();
        return result.toString();
    }

    final JsonObject executeJson(Request.Builder builder, Config config, TranslationCancellation cancellation) throws IOException {
        JsonElement json = execute(builder, config, cancellation);
        if (!json.isJsonObject()) throw invalid();
        return json.getAsJsonObject();
    }

    final JsonElement execute(Request.Builder builder, Config config, TranslationCancellation cancellation) throws IOException {
        cancellation.check();
        applyAuthHeaders(builder, config);
        long remaining = cancellation.remainingMillis();
        if (remaining <= 0) throw new SocketTimeoutException("Subtitle translation timed out");
        long timeoutMs = Math.min(DEFAULT_TIMEOUT_MS, remaining);
        OkHttpClient callClient = cancellation.isLive()
                ? client.newBuilder()
                        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        .connectTimeout(Math.min(timeoutMs, 10_000L), TimeUnit.MILLISECONDS)
                        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        .writeTimeout(Math.min(timeoutMs, 10_000L), TimeUnit.MILLISECONDS)
                        .build()
                : client;
        Call call = callClient.newCall(builder.header("Accept", "application/json").build());
        cancellation.track(call);
        try (Response response = call.execute()) {
            cancellation.check();
            if (response.isRedirect()) {
                if (isGoogleSorryLocation(response.header("Location"))) {
                    throw new RateLimited(0);
                }
                throw new IOException("Translation redirect blocked");
            }
            if (isGoogleSorryLocation(response.request().url().encodedPath())) {
                throw new RateLimited(0);
            }
            String text = readBoundedBody(response, cancellation);
            if (response.code() == 429 || response.code() == 529 || response.code() == 456) {
                throw new RateLimited(retryAfter(response, text));
            }
            if (response.code() == 413) throw new PayloadTooLarge();
            if (!response.isSuccessful()) throw new IOException("Translation service request failed");
            if (text.trim().isEmpty()) throw invalid();
            validateJson(text);
            JsonElement parsed = JsonParser.parseString(text);
            if (parsed.isJsonObject() && parsed.getAsJsonObject().has("error")) {
                JsonElement error = parsed.getAsJsonObject().get("error");
                if (error.isJsonObject() && error.getAsJsonObject().has("status")
                        && error.getAsJsonObject().get("status").isJsonPrimitive()
                        && "RESOURCE_EXHAUSTED".equals(error.getAsJsonObject().get("status").getAsString())) {
                    throw new RateLimited(retryAfter(response, text));
                }
                throw new IOException("Translation service request failed");
            }
            return parsed;
        } catch (RateLimited | PayloadTooLarge | SocketTimeoutException error) {
            throw error;
        } catch (IOException error) {
            cancellation.check();
            throw new IOException("Translation service request failed");
        } catch (RuntimeException error) {
            cancellation.check();
            throw invalid();
        } finally {
            cancellation.track(null);
        }
    }

    private static void applyAuthHeaders(Request.Builder builder, Config config) {
        String key = config.key() == null ? "" : config.key().trim();
        if (key.isEmpty()) return;
        switch (config.service()) {
            case MYMEMORY, GOOGLE_GTX -> {}
            case GEMINI -> builder.header("x-goog-api-key", key);
            case CLAUDE -> builder.header("x-api-key", key);
            case DEEPL -> builder.header("Authorization", "DeepL-Auth-Key " + key);
            case OPENAI, DEEPSEEK, DOUBAO, CLOUDFLARE, INDEX_TRANSLATE, CUSTOM -> builder.header("Authorization", "Bearer " + key);
        }
    }

    private static String readBoundedBody(Response response, TranslationCancellation cancellation) throws IOException {
        if (response.body() == null) return "";
        if (response.body().contentLength() > MAX_RESPONSE_BYTES) throw invalid();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream input = response.body().byteStream()) {
            byte[] chunk = new byte[8192];
            int count;
            while ((count = input.read(chunk)) != -1) {
                cancellation.check();
                if (buffer.size() + count > MAX_RESPONSE_BYTES) throw invalid();
                buffer.write(chunk, 0, count);
            }
        }
        return buffer.toString(StandardCharsets.UTF_8.name());
    }

    private static void validateJson(String text) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            validateValue(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
        } catch (IllegalStateException | IOException ignored) {
            throw invalid();
        }
    }

    private static void validateValue(JsonReader reader, int depth) throws IOException {
        if (depth > 32) throw invalid();
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                HashSet<String> names = new HashSet<>();
                while (reader.hasNext()) {
                    if (!names.add(reader.nextName())) throw invalid();
                    validateValue(reader, depth + 1);
                }
                reader.endObject();
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                while (reader.hasNext()) validateValue(reader, depth + 1);
                reader.endArray();
            }
            case STRING, NUMBER -> reader.nextString();
            case BOOLEAN -> reader.nextBoolean();
            case NULL -> reader.nextNull();
            default -> throw invalid();
        }
    }

    final HttpUrl operationUrl(Config config) throws IOException {
        HttpUrl url = config.getUrl();
        if (url == null) throw new IOException("Invalid translation endpoint");
        return url;
    }

    private static HttpUrl deepLUrl(HttpUrl baseUrl) {
        String path = baseUrl.encodedPath().replaceAll("/+$", "");
        if (path.endsWith("/translate")) return baseUrl;
        String suffix = path.endsWith("/v2") ? "/translate" : "/v2/translate";
        return baseUrl.newBuilder().encodedPath(path + suffix).build();
    }

    private static boolean isGoogleSorryLocation(String value) {
        if (value == null) return false;
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("/sorry/") || lower.contains("/sorry?") || lower.endsWith("/sorry");
    }

    private HttpUrl geminiUrl(Config config) throws IOException {
        HttpUrl url = operationUrl(config);
        String path = url.encodedPath().replaceAll("/+$", "");
        if (path.contains(":generateContent") || path.endsWith("/interactions")) return url;
        String model = config.getModel();
        if (model.startsWith("models/")) model = model.substring("models/".length());
        if (model.trim().isEmpty()) model = "gemini-2.5-flash-lite";
        String base = path.isEmpty() ? "/v1beta" : path;
        return url.newBuilder().encodedPath(base + "/models/" + model + ":generateContent").build();
    }

    static HttpUrl appendPath(HttpUrl url, String suffix) {
        String path = url.encodedPath().replaceAll("/+$", "");
        return path.endsWith(suffix) ? url : url.newBuilder().encodedPath(path + suffix).build();
    }

    static RequestBody body(JsonObject payload) throws IOException {
        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_REQUEST_BYTES) throw new PayloadTooLarge();
        return RequestBody.create(bytes, JSON);
    }

    static String nonBlank(JsonElement element) throws IOException {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString() || element.getAsString().trim().isEmpty()) {
            throw invalid();
        }
        return element.getAsString();
    }

    static IOException invalid() {
        return new IOException("Invalid translation service response");
    }

    static long retryAfter(Response response, String body) {
        long delay = 0;
        String header = response.header("Retry-After");
        if (header != null && !header.trim().isEmpty()) {
            try {
                delay = Math.min(60_000L, Math.max(0L, (long) (Double.parseDouble(header.trim()) * 1000.0)));
            } catch (NumberFormatException ignored) {}
        }
        if (body != null && !body.trim().isEmpty()) {
            try {
                JsonElement root = JsonParser.parseString(body);
                if (root.isJsonObject() && root.getAsJsonObject().has("error") && root.getAsJsonObject().get("error").isJsonObject()) {
                    JsonObject error = root.getAsJsonObject().getAsJsonObject("error");
                    if (error.has("details") && error.get("details").isJsonArray()) {
                        for (JsonElement element : error.getAsJsonArray("details")) {
                            if (!element.isJsonObject()) continue;
                            JsonObject detail = element.getAsJsonObject();
                            if (detail.has("@type") && detail.get("@type").isJsonPrimitive()
                                    && detail.get("@type").getAsString().endsWith("google.rpc.RetryInfo")
                                    && detail.has("retryDelay") && detail.get("retryDelay").isJsonPrimitive()) {
                                delay = Math.max(delay, parseDurationMillis(detail.get("retryDelay").getAsString()));
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {}
        }
        return delay;
    }

    private static long parseDurationMillis(String value) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.endsWith("ms")) {
            return Math.min(60_000L, Math.max(0L, (long) Double.parseDouble(trimmed.substring(0, trimmed.length() - 2))));
        }
        if (trimmed.endsWith("s")) {
            return Math.min(60_000L, Math.max(0L, (long) (Double.parseDouble(trimmed.substring(0, trimmed.length() - 1)) * 1000.0)));
        }
        return 0L;
    }

    private static String mapDeepLLanguage(String language) {
        if ("zh-CN".equalsIgnoreCase(language)) return "ZH-HANS";
        if ("zh-TW".equalsIgnoreCase(language)) return "ZH-HANT";
        if ("pt".equalsIgnoreCase(language)) return "PT-PT";
        return language.toUpperCase(Locale.ROOT);
    }

    private static String mapCloudflareLanguage(String language) {
        String lower = language.toLowerCase(Locale.ROOT);
        int dash = lower.indexOf('-');
        return dash > 0 ? lower.substring(0, dash) : lower;
    }
}
