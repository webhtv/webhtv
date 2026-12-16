package com.fongmi.android.tv.bean;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class Service {

    public static final Service EMPTY = new Service();

    @SerializedName("subtitle")
    @JsonAdapter(SubtitleTokensAdapter.class)
    private Map<String, String> subtitleTokens;
    @SerializedName("translation")
    @JsonAdapter(TranslationAdapter.class)
    private Translation translation;

    public static Service objectFrom(@Nullable JsonElement element) {
        if (element == null || !element.isJsonObject()) return EMPTY;
        return App.gson().fromJson(element, Service.class);
    }

    public String getSubtitleToken(String name) {
        return subtitleTokens == null ? "" : subtitleTokens.getOrDefault(name, "");
    }

    public Group getSubtitleTranslation() {
        return translation == null ? Group.EMPTY : translation.subtitle;
    }

    public static final class Group {

        public static final Group EMPTY = new Group("", List.of(), Map.of());

        private final String targetLanguage;
        private final List<String> priority;
        private final Map<String, Provider> providers;

        private Group(String targetLanguage, List<String> priority, Map<String, Provider> providers) {
            this.targetLanguage = targetLanguage;
            this.priority = List.copyOf(priority);
            this.providers = Map.copyOf(providers);
        }

        public String getTargetLanguage() {
            return targetLanguage;
        }

        public List<String> getPriority() {
            return priority;
        }

        public Provider getProvider(String name) {
            if (name == null) return Provider.EMPTY;
            return providers.getOrDefault(name.trim().toUpperCase(Locale.ROOT), Provider.EMPTY);
        }
    }

    public static final class Provider {

        public static final Provider EMPTY = new Provider(new JsonObject());

        @SerializedName("key")
        private final String key;
        @SerializedName("endpoint")
        private final String endpoint;
        @SerializedName("model")
        private final String model;
        @SerializedName("accountId")
        private final String accountId;

        private Provider(JsonObject fields) {
            key = string(fields.get("key"));
            endpoint = string(fields.get("endpoint"));
            model = string(fields.get("model"));
            accountId = string(fields.get("accountId"));
        }

        public String getKey() {
            return key;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public String getModel() {
            return model;
        }

        public String getAccountId() {
            return accountId;
        }

    }

    private static final class Translation {
        private final Group subtitle;

        private Translation(Group subtitle) {
            this.subtitle = subtitle;
        }
    }

    private static final class TranslationAdapter implements JsonDeserializer<Translation>, JsonSerializer<Translation> {
        private static final Set<String> PROVIDERS = Set.of("DEEPL", "GEMINI", "OPENAI", "CLAUDE", "DEEPSEEK", "DOUBAO", "CLOUDFLARE", "INDEX_TRANSLATE", "MYMEMORY", "GOOGLE_GTX", "CUSTOM");

        @Override
        public Translation deserialize(JsonElement element, Type type, JsonDeserializationContext context) {
            if (element == null || !element.isJsonObject()) return null;
            JsonElement subtitle = element.getAsJsonObject().get("subtitle");
            if (subtitle == null || !subtitle.isJsonObject()) return null;
            JsonObject fields = subtitle.getAsJsonObject();
            String language = string(fields.get("targetLanguage"));
            List<String> priority = readPriority(fields.get("priority"));
            Map<String, Provider> providers = new HashMap<>();
            readProviders(fields, providers);
            JsonElement nested = fields.get("providers");
            if (nested != null && nested.isJsonObject()) readProviders(nested.getAsJsonObject(), providers);
            if (language.isEmpty() && priority.isEmpty() && providers.isEmpty()) return null;
            return new Translation(new Group(language, priority, providers));
        }

        private void readProviders(JsonObject fields, Map<String, Provider> providers) {
            for (Map.Entry<String, JsonElement> entry : fields.entrySet()) {
                String name = entry.getKey().trim().toUpperCase(Locale.ROOT);
                if (PROVIDERS.contains(name) && entry.getValue().isJsonObject()) {
                    providers.put(name, new Provider(entry.getValue().getAsJsonObject()));
                }
            }
        }

        @Override
        public JsonElement serialize(Translation translation, Type type, JsonSerializationContext context) {
            Group group = translation.subtitle;
            JsonObject subtitle = new JsonObject();
            if (!group.targetLanguage.isEmpty()) subtitle.addProperty("targetLanguage", group.targetLanguage);
            if (!group.priority.isEmpty()) subtitle.add("priority", context.serialize(group.priority));
            group.providers.forEach((name, provider) -> subtitle.add(name, context.serialize(provider)));
            JsonObject result = new JsonObject();
            result.add("subtitle", subtitle);
            return result;
        }

        private List<String> readPriority(@Nullable JsonElement element) {
            if (element == null || !element.isJsonArray()) return List.of();
            List<String> priority = new ArrayList<>();
            for (JsonElement value : element.getAsJsonArray()) {
                String name = string(value).toUpperCase(Locale.ROOT);
                if (PROVIDERS.contains(name) && !priority.contains(name)) priority.add(name);
            }
            return List.copyOf(priority);
        }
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
