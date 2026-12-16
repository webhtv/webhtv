package com.fongmi.android.tv.bean;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class Service {

    public static final Service EMPTY = new Service();

    @SerializedName("subtitle")
    @JsonAdapter(SubtitleTokensAdapter.class)
    private Map<String, String> subtitleTokens;

    public static Service objectFrom(@Nullable JsonElement element) {
        if (element == null || !element.isJsonObject()) return EMPTY;
        return App.gson().fromJson(element, Service.class);
    }

    public String getSubtitleToken(String name) {
        return subtitleTokens == null ? "" : subtitleTokens.getOrDefault(name, "");
    }

    private static final class SubtitleTokensAdapter implements JsonDeserializer<Map<String, String>> {

        @Override
        public Map<String, String> deserialize(JsonElement element, Type type, JsonDeserializationContext context) {
            if (!element.isJsonObject()) return Map.of();
            Map<String, String> tokens = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) addToken(tokens, entry);
            return Map.copyOf(tokens);
        }

        private void addToken(Map<String, String> tokens, Map.Entry<String, JsonElement> entry) {
            String token = string(entry.getValue());
            if (!token.isEmpty()) tokens.put(entry.getKey().toUpperCase(Locale.ROOT), token);
        }
    }

    private static String string(@Nullable JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString() ? element.getAsString().trim() : "";
    }
}
