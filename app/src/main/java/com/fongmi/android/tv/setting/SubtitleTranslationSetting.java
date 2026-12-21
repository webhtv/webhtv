package com.fongmi.android.tv.setting;

import android.content.SharedPreferences;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Service.Group;
import com.fongmi.android.tv.bean.Service.Provider;
import com.github.catvod.utils.Prefers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import okhttp3.HttpUrl;

public final class SubtitleTranslationSetting {

    public static final List<String> TARGET_LANGUAGES = List.of("zh-CN", "zh-TW", "en", "ja", "ko", "es", "fr", "de", "pt", "vi", "id", "th");

    private static final String PREFIX = "subtitle_translation_";
    private static final String TARGET_LANGUAGE = PREFIX + "target_language";
    private static final String PRIORITY = PREFIX + "priority";
    private static final String DEEPL_FREE_URL = "https://api-free.deepl.com/v2/translate";
    private static final String DEEPL_PRO_URL = "https://api.deepl.com/v2/translate";
    private static final String CLOUDFLARE_HOST = "api.cloudflare.com";

    private SubtitleTranslationSetting() {
    }

    public enum Service {
        DEEPL(R.string.translation_service_deepl, true, true),
        GEMINI(R.string.translation_service_gemini, true, true, "gemini-2.5-flash-lite", "gemini-2.5-flash"),
        OPENAI(R.string.translation_service_openai, true, true, "gpt-4.1-mini", "gpt-4o-mini"),
        CLAUDE(R.string.translation_service_claude, true, true, "claude-haiku-4-5", "claude-sonnet-4-5"),
        DEEPSEEK(R.string.translation_service_deepseek, true, true, "deepseek-chat"),
        DOUBAO(R.string.translation_service_doubao, true, true, "doubao-1-5-lite-32k-250115", "doubao-1-5-pro-32k-250115"),
        CLOUDFLARE(R.string.translation_service_cloudflare, true, true, "@cf/google/gemma-3-12b-it", "@cf/qwen/qwen2.5-14b-instruct", "@cf/meta/m2m100-1.2b"),
        INDEX_TRANSLATE(R.string.translation_service_index_translate, false, true, "Index-Translate-35B-A3B", "Index-Translate-9B", "Index-Translate-2B"),
        MYMEMORY(R.string.translation_service_mymemory, false, false),
        GOOGLE_GTX(R.string.translation_service_google_gtx, false, false),
        CUSTOM(R.string.translation_service_custom, true, true);

        @StringRes
        public final int label;
        private final boolean hasKey;
        private final boolean hasEndpoint;
        private final List<String> models;

        Service(@StringRes int label, boolean hasKey, boolean hasEndpoint, String... models) {
            this.label = label;
            this.hasKey = hasKey;
            this.hasEndpoint = hasEndpoint;
            this.models = List.of(models);
        }

        public boolean hasKey() {
            return hasKey;
        }

        public boolean hasEndpoint() {
            return hasEndpoint;
        }

        public boolean hasModel() {
            return !models.isEmpty();
        }

        public List<String> getModels() {
            return models;
        }

        @Nullable
        public static Service find(@Nullable String name) {
            if (name == null) return null;
            String normalized = name.trim().toUpperCase(Locale.ROOT);
            for (Service service : values()) {
                if (service.name().equals(normalized)) return service;
            }
            return null;
        }

        private String pref(String field) {
            return PREFIX + name().toLowerCase(Locale.ROOT) + "_" + field;
        }
    }

    public record Config(Service service, String endpoint, String key, String model) {

        public Config {
            if (service == null) throw new IllegalArgumentException("service is required");
            endpoint = service.hasEndpoint() && endpoint != null ? endpoint.trim() : "";
            key = service.hasKey() && key != null ? key.trim() : "";
            model = service.hasModel() && model != null ? model.trim() : "";
        }

        public String getDefaultEndpoint() {
            return switch (service) {
                case DEEPL -> key.endsWith(":fx") ? DEEPL_FREE_URL : DEEPL_PRO_URL;
                case GEMINI -> "https://generativelanguage.googleapis.com/v1beta";
                case OPENAI -> "https://api.openai.com/v1";
                case CLAUDE -> "https://api.anthropic.com/v1";
                case DEEPSEEK -> "https://api.deepseek.com/v1";
                case DOUBAO -> "https://ark.cn-beijing.volces.com/api/v3";
                case CLOUDFLARE -> "https://api.cloudflare.com/client/v4/accounts/<account-id>";
                case INDEX_TRANSLATE -> "https://index-translate.bilibili.com/v1";
                case MYMEMORY -> "https://api.mymemory.translated.net/get";
                case GOOGLE_GTX -> "https://translate.googleapis.com/translate_a/single";
                case CUSTOM -> "";
            };
        }

        public String getDefaultModel() {
            if (!service.hasModel()) return "";
            if (service == Service.OPENAI && !isOfficialOpenAi(getUrl())) return "";
            return service.getModels().get(0);
        }

        public String getModel() {
            if (model.isEmpty()) return getDefaultModel();
            if (service == Service.GEMINI && model.startsWith("models/")) return model.substring("models/".length());
            return model;
        }

        public Config withResolvedModel() {
            if (!model.isEmpty()) return this;
            String resolved = getDefaultModel();
            return resolved.isEmpty() ? this : new Config(service, endpoint, key, resolved);
        }

        @Nullable
        public HttpUrl getUrl() {
            if (service == Service.CLOUDFLARE) return parseCloudflareUrl(endpoint);
            String raw = endpoint.isEmpty() ? getDefaultEndpoint() : endpoint;
            if (raw.isEmpty()) return null;
            return stripTrailingSlash(HttpUrl.parse(raw));
        }

        public boolean isReady() {
            HttpUrl url = getUrl();
            if (!isSafeEndpointUrl(service, url, key)) return false;
            if (requiresKey(url) && key.isEmpty()) return false;
            if (!isHeaderSafeKey(key)) return false;
            if (service.hasModel()) {
                String resolved = getModel();
                if (resolved.isEmpty()) return false;
                if (service == Service.GEMINI && !resolved.matches("[A-Za-z0-9._-]+")) return false;
                if (service == Service.CLOUDFLARE && !TranslationModelSource.isCloudflareModel(resolved)) return false;
            }
            return true;
        }

        public static boolean isOfficialOpenAi(@Nullable HttpUrl endpoint) {
            return endpoint != null && "api.openai.com".equalsIgnoreCase(endpoint.host());
        }

        private boolean requiresKey(HttpUrl url) {
            return service.hasKey() && service != Service.CUSTOM && (service != Service.OPENAI || isOfficialOpenAi(url));
        }

        @Override
        public String toString() {
            return service.name();
        }

        private boolean hasConnection() {
            return !endpoint.isEmpty() || !key.isEmpty();
        }
    }

    public record Option(Config config, boolean enabled, Config inherited) {

        public Service service() {
            return config.service();
        }

        public boolean isReady() {
            return enabled && config.isReady();
        }
    }

    public static String getTargetLanguage() {
        String local = Prefers.getString(TARGET_LANGUAGE).trim();
        if (TARGET_LANGUAGES.contains(local)) return local;
        String inherited = group().getTargetLanguage();
        if (TARGET_LANGUAGES.contains(inherited)) return inherited;
        return defaultDeviceLanguage();
    }

    public static void putTargetLanguage(String language) {
        String normalized = language == null ? "" : language.trim();
        if (TARGET_LANGUAGES.contains(normalized)) Prefers.put(TARGET_LANGUAGE, normalized);
    }

    public static List<Option> getOptions() {
        Group group = group();
        return getPriority(group).stream().map(service -> getOption(service, group.getProvider(service.name()))).toList();
    }

    public static Option getOption(Service service) {
        return getOption(service, group().getProvider(service.name()));
    }

    public static List<Config> getReadyConfigs() {
        return getOptions().stream().filter(Option::isReady).map(Option::config).toList();
    }

    public static Config getLocalConfig(Service service) {
        String endpoint = service.hasEndpoint() ? Prefers.getString(service.pref("endpoint")).trim() : "";
        String key = service.hasKey() ? Prefers.getString(service.pref("key")).trim() : "";
        String model = service.hasModel() ? Prefers.getString(service.pref("model")).trim() : "";
        return new Config(service, endpoint, key, model);
    }

    public static void put(Service service, boolean enabled, @Nullable String editedEndpoint, @Nullable String editedKey, @Nullable String editedModel) {
        SharedPreferences.Editor editor = Prefers.getPrefers().edit().putBoolean(service.pref("enabled"), enabled);
        if (service.hasEndpoint() && editedEndpoint != null) putOrRemove(editor, service.pref("endpoint"), editedEndpoint.trim());
        if (service.hasKey() && editedKey != null) putOrRemove(editor, service.pref("key"), editedKey.trim());
        if (service.hasModel() && editedModel != null) putOrRemove(editor, service.pref("model"), editedModel.trim());
        editor.apply();
    }

    public static void putPriority(List<Service> services) {
        List<Service> ordered = normalizePriority(services);
        String value = ordered.stream().map(Service::name).collect(Collectors.joining(","));
        Prefers.put(PRIORITY, value);
    }

    public static boolean move(Service service, int delta) {
        if (service == null || delta == 0) return false;
        List<Service> current = new ArrayList<>(getPriority(group()));
        int from = current.indexOf(service);
        int to = from + delta;
        if (from < 0 || to < 0 || to >= current.size()) return false;
        current.remove(from);
        current.add(to, service);
        putPriority(current);
        return true;
    }

    public static boolean isValidEndpoint(Service service, String value) {
        if (service == null || !service.hasEndpoint()) return false;
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) return false;
        if (service == Service.CLOUDFLARE) return parseCloudflareUrl(trimmed) != null;
        HttpUrl url = stripTrailingSlash(HttpUrl.parse(trimmed));
        return isSafeEndpointUrl(service, url, "");
    }

    public static String getLanguageDisplayName(String code) {
        if (code == null || code.isBlank()) return "";
        Locale display = Locale.getDefault();
        boolean zh = "zh".equalsIgnoreCase(display.getLanguage());
        boolean hant = isTraditionalChinese(display);
        return switch (code.trim()) {
            case "zh-CN" -> zh ? (hant ? "簡體中文" : "简体中文") : "Simplified Chinese";
            case "zh-TW" -> zh ? (hant ? "繁體中文" : "繁体中文") : "Traditional Chinese";
            default -> {
                Locale target = Locale.forLanguageTag(code.trim());
                String name = target.getDisplayName(display);
                yield name == null || name.isBlank() ? code.trim() : name;
            }
        };
    }

    private static Option getOption(Service service, Provider provider) {
        Config inherited = inheritedConfig(service, provider);
        Config local = getLocalConfig(service);
        Config effective = mergeConfig(local, inherited);
        boolean enabled = isEnabled(service, inherited, effective);
        return new Option(effective, enabled, inherited);
    }

    private static Config inheritedConfig(Service service, Provider provider) {
        String endpoint = service == Service.CLOUDFLARE ? firstNonEmpty(provider.getAccountId(), provider.getEndpoint()) : provider.getEndpoint();
        return new Config(service, endpoint, provider.getKey(), provider.getModel());
    }

    private static Config mergeConfig(Config local, Config inherited) {
        if (local.service() == Service.CUSTOM) return local;
        // A key and endpoint must always come from the same source.
        if (local.hasConnection() && !inherited.endpoint().isEmpty()) return local;
        String model = local.model().isEmpty() ? inherited.model() : local.model();
        Config connection = local.hasConnection() ? local : inherited;
        return new Config(local.service(), connection.endpoint(), connection.key(), model);
    }

    private static boolean isEnabled(Service service, Config inherited, Config effective) {
        String key = service.pref("enabled");
        SharedPreferences prefs = Prefers.getPrefers();
        if (prefs.contains(key)) return Prefers.getBoolean(key, false);
        if (service == Service.CUSTOM) return false;
        if (!service.hasKey()) return true;
        return inherited.hasConnection() && effective.isReady();
    }

    private static List<Service> getPriority(Group group) {
        String saved = Prefers.getString(PRIORITY).trim();
        List<Service> parsed = new ArrayList<>();
        if (!saved.isEmpty()) {
            for (String item : saved.split(",")) {
                Service service = Service.find(item);
                if (service != null) parsed.add(service);
            }
        } else {
            for (String item : group.getPriority()) {
                Service service = Service.find(item);
                if (service != null) parsed.add(service);
            }
        }
        return normalizePriority(parsed);
    }

    private static List<Service> normalizePriority(List<Service> services) {
        Set<Service> ordered = new LinkedHashSet<>();
        if (services != null) {
            for (Service service : services) {
                if (service != null) ordered.add(service);
            }
        }
        ordered.addAll(Arrays.asList(Service.values()));
        return List.copyOf(ordered);
    }

    private static void putOrRemove(SharedPreferences.Editor editor, String key, String value) {
        if (value.isEmpty()) editor.remove(key);
        else editor.putString(key, value);
    }

    private static Group group() {
        return VodConfig.get().getService().getSubtitleTranslation();
    }

    private static String defaultDeviceLanguage() {
        Locale locale = Locale.getDefault();
        if ("zh".equalsIgnoreCase(locale.getLanguage())) {
            return isTraditionalChinese(locale) ? "zh-TW" : "zh-CN";
        }
        String language = locale.getLanguage().toLowerCase(Locale.ROOT);
        return TARGET_LANGUAGES.contains(language) ? language : "en";
    }

    private static boolean isTraditionalChinese(Locale locale) {
        String script = locale.getScript();
        if ("Hant".equalsIgnoreCase(script)) return true;
        if ("Hans".equalsIgnoreCase(script)) return false;
        String country = locale.getCountry();
        return "TW".equalsIgnoreCase(country) || "HK".equalsIgnoreCase(country) || "MO".equalsIgnoreCase(country);
    }

    private static boolean isSafeEndpointUrl(Service service, @Nullable HttpUrl url, String key) {
        if (url == null || !url.encodedUsername().isEmpty() || !url.encodedPassword().isEmpty() || url.query() != null || url.fragment() != null) return false;
        if (url.isHttps()) return true;
        return (service == Service.OPENAI || service == Service.CUSTOM) && key.isEmpty();
    }

    private static boolean isHeaderSafeKey(String key) {
        return key.chars().allMatch(value -> value > 32 && value < 127);
    }

    @Nullable
    private static HttpUrl parseCloudflareUrl(String value) {
        if (value == null || value.isEmpty()) return null;
        if (isCloudflareAccount(value)) {
            return HttpUrl.get("https://" + CLOUDFLARE_HOST + "/client/v4/accounts/" + value);
        }
        HttpUrl parsed = stripTrailingSlash(HttpUrl.parse(value));
        if (parsed == null || !parsed.isHttps() || !CLOUDFLARE_HOST.equalsIgnoreCase(parsed.host())) return null;
        if (!parsed.encodedUsername().isEmpty() || !parsed.encodedPassword().isEmpty() || parsed.query() != null || parsed.fragment() != null) return null;
        List<String> segments = parsed.pathSegments();
        if (segments.size() >= 4 && "client".equals(segments.get(0)) && "v4".equals(segments.get(1)) && "accounts".equals(segments.get(2)) && isCloudflareAccount(segments.get(3))) {
            return parsed;
        }
        return null;
    }

    private static boolean isCloudflareAccount(String value) {
        return value.matches("[0-9a-fA-F]{32}");
    }

    @Nullable
    private static HttpUrl stripTrailingSlash(@Nullable HttpUrl url) {
        if (url == null) return null;
        String path = url.encodedPath();
        int end = path.length();
        while (end > 1 && path.charAt(end - 1) == '/') end--;
        return end == path.length() ? url : url.newBuilder().encodedPath(path.substring(0, end)).build();
    }

    private static String firstNonEmpty(String first, String second) {
        return first != null && !first.isEmpty() ? first : (second == null ? "" : second);
    }
}
