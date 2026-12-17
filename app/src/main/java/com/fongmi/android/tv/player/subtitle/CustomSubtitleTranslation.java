package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/** Custom translation service implementing POST /v1/translate with strict id/text segment validation. */
public final class CustomSubtitleTranslation extends SubtitleTranslationApi {
    public CustomSubtitleTranslation() {
        super();
    }

    CustomSubtitleTranslation(OkHttpClient client) {
        super(client);
    }

    @Override
    public List<String> translate(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        if (texts == null || texts.isEmpty()) return List.of();
        if (config == null) throw new IOException("Missing translation service");
        cancellation.check();
        HttpUrl url = resolveEndpoint(operationUrl(config));
        JsonObject payload = new JsonObject();
        payload.addProperty("target_language", language);
        if (!config.getModel().trim().isEmpty()) payload.addProperty("model", config.getModel());
        JsonArray segments = new JsonArray();
        for (int i = 0; i < texts.size(); i++) {
            JsonObject segment = new JsonObject();
            segment.addProperty("id", Integer.toString(i + 1));
            segment.addProperty("text", texts.get(i));
            segments.add(segment);
        }
        payload.add("segments", segments);
        JsonObject response = executeJson(new Request.Builder().url(url).post(body(payload)), config, cancellation);
        return decodeSegments(response, texts.size());
    }

    static HttpUrl resolveEndpoint(HttpUrl baseUrl) {
        String path = baseUrl.encodedPath().replaceAll("/+$", "");
        if (path.endsWith("/v1/translate")) return baseUrl;
        String suffix = path.endsWith("/v1") ? "/translate" : "/v1/translate";
        return baseUrl.newBuilder().encodedPath(path + suffix).build();
    }

    static List<String> decodeSegments(JsonObject response, int expected) throws IOException {
        if (response == null || !response.has("segments") || !response.get("segments").isJsonArray()) {
            throw NumberedSubtitleTranslations.invalid();
        }
        JsonArray translated = response.getAsJsonArray("segments");
        if (translated.size() != expected) throw NumberedSubtitleTranslations.invalid();
        String[] result = new String[expected];
        for (JsonElement value : translated) {
            if (!value.isJsonObject()) throw NumberedSubtitleTranslations.invalid();
            JsonObject segment = value.getAsJsonObject();
            if (segment.size() != 2 || !segment.has("id") || !segment.has("text")
                    || !segment.get("id").isJsonPrimitive() || segment.get("id").getAsJsonPrimitive().isBoolean()
                    || !segment.get("text").isJsonPrimitive() || !segment.get("text").getAsJsonPrimitive().isString()) {
                throw NumberedSubtitleTranslations.invalid();
            }
            String idText = segment.get("id").getAsString();
            int id;
            try {
                id = Integer.parseInt(idText);
            } catch (NumberFormatException ignored) {
                throw NumberedSubtitleTranslations.invalid();
            }
            String text = segment.get("text").getAsString();
            if (id < 1 || id > expected || !Integer.toString(id).equals(idText)
                    || result[id - 1] != null || text.trim().isEmpty()) {
                throw NumberedSubtitleTranslations.invalid();
            }
            result[id - 1] = text;
        }
        return Collections.unmodifiableList(new ArrayList<>(Arrays.asList(result)));
    }
}
