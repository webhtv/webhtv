package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/** Public no-key translation APIs: MyMemory and Google GTX. */
public final class PublicSubtitleTranslationApi extends SubtitleTranslationApi {
    static final int MYMEMORY_MAX_BYTES = 500;

    public PublicSubtitleTranslationApi() {
        super();
    }

    PublicSubtitleTranslationApi(OkHttpClient client) {
        super(client);
    }

    @Override
    public int batchSize(Config config) {
        return 1;
    }

    @Override
    public List<String> translate(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        if (texts == null || texts.isEmpty()) return List.of();
        if (config == null || config.service() == null) throw new IOException("Missing translation service");
        cancellation.check();
        return switch (config.service()) {
            case MYMEMORY -> myMemory(config, texts, language, cancellation);
            case GOOGLE_GTX -> googleGtx(config, texts, language, cancellation);
            default -> throw new IOException("Unsupported public translation service");
        };
    }

    private List<String> myMemory(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        List<String> result = new ArrayList<>(texts.size());
        HttpUrl baseUrl = operationUrl(config);
        for (String text : texts) {
            cancellation.check();
            if (text == null || text.trim().isEmpty()) throw invalid();
            if (text.getBytes(StandardCharsets.UTF_8).length > MYMEMORY_MAX_BYTES) throw new PayloadTooLarge();
            HttpUrl url = baseUrl.newBuilder()
                    .addQueryParameter("q", text)
                    .addQueryParameter("langpair", "Autodetect|" + language)
                    .build();
            JsonObject body = executeJson(new Request.Builder().url(url).get(), config, cancellation);
            if (body.has("quotaFinished") && body.get("quotaFinished").isJsonPrimitive()
                    && body.get("quotaFinished").getAsBoolean()) {
                throw new RateLimited(0);
            }
            if (body.has("responseStatus") && body.get("responseStatus").isJsonPrimitive()) {
                int status = parseIntQuietly(body.get("responseStatus").getAsString(), 200);
                if (status == 429) throw new RateLimited(0);
                if (status != 200) throw new IOException("Translation service request failed");
            }
            JsonObject data = body.has("responseData") && body.get("responseData").isJsonObject()
                    ? body.getAsJsonObject("responseData") : null;
            if (data == null) throw invalid();
            String translated = nonBlank(data.get("translatedText"));
            if (translated.toUpperCase(Locale.ROOT).contains("MYMEMORY WARNING:")) {
                throw new RateLimited(0);
            }
            result.add(translated);
        }
        return result;
    }

    private List<String> googleGtx(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        List<String> result = new ArrayList<>(texts.size());
        HttpUrl baseUrl = operationUrl(config);
        for (String text : texts) {
            cancellation.check();
            if (text == null || text.trim().isEmpty()) throw invalid();
            HttpUrl url = baseUrl.newBuilder()
                    .addQueryParameter("client", "gtx")
                    .addQueryParameter("sl", "auto")
                    .addQueryParameter("tl", language)
                    .addQueryParameter("dt", "t")
                    .addQueryParameter("q", text)
                    .build();
            JsonElement json = execute(new Request.Builder().url(url).get(), config, cancellation);
            if (!json.isJsonArray() || json.getAsJsonArray().size() == 0 || !json.getAsJsonArray().get(0).isJsonArray()) {
                throw invalid();
            }
            StringBuilder translated = new StringBuilder();
            JsonArray sentences = json.getAsJsonArray().get(0).getAsJsonArray();
            for (JsonElement row : sentences) {
                if (!row.isJsonArray() || row.getAsJsonArray().size() == 0) continue;
                JsonElement piece = row.getAsJsonArray().get(0);
                if (piece != null && !piece.isJsonNull() && piece.isJsonPrimitive() && piece.getAsJsonPrimitive().isString()) {
                    translated.append(piece.getAsString());
                }
            }
            String value = translated.toString();
            if (value.trim().isEmpty()) throw invalid();
            result.add(value);
        }
        return result;
    }

    private static int parseIntQuietly(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
