package com.fongmi.android.tv.setting;

import android.content.SharedPreferences;
import android.content.res.Resources;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.text.Collator;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class SubtitleServiceSetting {

    private static final String ASSRT_TOKEN = "subtitle_search_token";
    private static final String LEGACY_ASSRT_MIGRATED = "subtitle_service_legacy_assrt_migrated";

    private SubtitleServiceSetting() {
    }

    public static List<Option> getOptions() {
        var config = VodConfig.get().getService();
        Resources resources = App.get().getResources();
        Collator collator = Collator.getInstance(resources.getConfiguration().getLocales().get(0));
        Comparator<Service> order = Comparator.comparing(SubtitleServiceSetting::hasChineseName).reversed()
                .thenComparing(service -> service.needsToken)
                .thenComparing(service -> resources.getString(service.label), collator);
        return Arrays.stream(Service.values()).sorted(order)
                .map(service -> getOption(service, config.getSubtitleToken(service.name()))).toList();
    }

    private static boolean hasChineseName(Service service) {
        String name = App.get().getString(service.label);
        return name.codePoints().anyMatch(codePoint -> Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN);
    }

    public static List<Option> getReadyOptions() {
        return getOptions().stream().filter(Option::isReady).toList();
    }

    public static Option getOption(Service service) {
        return getOption(service, VodConfig.get().getService().getSubtitleToken(service.name()));
    }

    private static Option getOption(Service service, String configuredToken) {
        String token = getEffectiveToken(service, getToken(service), configuredToken);
        boolean enabled = Prefers.getBoolean(service.preference("enabled"), service.isTokenValid(token));
        return new Option(service, enabled, token);
    }

    public static boolean canEnable(Service service, @Nullable String editedToken) {
        String configuredToken = VodConfig.get().getService().getSubtitleToken(service.name());
        String localToken = editedToken == null ? getToken(service) : editedToken.trim();
        return service.isTokenValid(getEffectiveToken(service, localToken, configuredToken));
    }

    public static synchronized void put(Service service, boolean enabled, @Nullable String editedToken) {
        SharedPreferences.Editor editor = Prefers.getPrefers().edit().putBoolean(service.preference("enabled"), enabled);
        if (service == Service.ASSRT) editor.putBoolean(LEGACY_ASSRT_MIGRATED, true);
        if (service.needsToken && editedToken != null) {
            String key = getTokenKey(service);
            String token = editedToken.trim();
            if (token.isEmpty()) editor.remove(key);
            else editor.putString(key, token);
        }
        editor.apply();
    }

    public static String getToken(Service service) {
        if (service == Service.ASSRT) migrateLegacyAssrtIfNeeded();
        return service.needsToken ? Prefers.getString(getTokenKey(service)).trim() : "";
    }

    private static synchronized void migrateLegacyAssrtIfNeeded() {
        SharedPreferences prefs = Prefers.getPrefers();
        if (prefs.getBoolean(LEGACY_ASSRT_MIGRATED, false)) return;
        SharedPreferences.Editor editor = prefs.edit().putBoolean(LEGACY_ASSRT_MIGRATED, true);
        String enabledKey = Service.ASSRT.preference("enabled");
        if (!prefs.contains(enabledKey) && Prefers.getString(ASSRT_TOKEN).trim().isEmpty()) {
            String token = readLegacyAssrtToken();
            if (Service.ASSRT.isTokenValid(token)) editor.putString(ASSRT_TOKEN, token).putBoolean(enabledKey, true);
        }
        editor.apply();
    }

    private static String readLegacyAssrtToken() {
        try {
            JsonElement root = JsonParser.parseString(Prefers.getString("subtitle_source_environment"));
            if (root.isJsonObject()) {
                String nested = environmentToken(root.getAsJsonObject().get("assrt"));
                if (Service.ASSRT.isTokenValid(nested)) return nested;
                String token = environmentToken(root);
                if (Service.ASSRT.isTokenValid(token)) return token;
            }
        } catch (JsonParseException ignored) {
        }
        return Prefers.getString("subtitle_assrt_token").trim();
    }

    private static String environmentToken(@Nullable JsonElement environment) {
        if (environment == null || !environment.isJsonObject()) return "";
        JsonElement token = environment.getAsJsonObject().get("ASSRT_TOKEN");
        if (token == null || !token.isJsonPrimitive() || !token.getAsJsonPrimitive().isString()) return "";
        return token.getAsString().trim();
    }

    private static String getTokenKey(Service service) {
        return service == Service.ASSRT ? ASSRT_TOKEN : service.preference("token");
    }

    private static String getEffectiveToken(Service service, String token, String configuredToken) {
        if (!service.needsToken) return "";
        return token.isEmpty() ? configuredToken : token;
    }

    public enum Service {
        XUNLEI(R.string.subtitle_service_xunlei, "xunlei", false),
        SHOOTER(R.string.subtitle_service_shooter, "shooter", false),
        ASSRT(R.string.subtitle_service_assrt, "assrt", true),
        SUBTITLEDB(R.string.subtitle_service_subtitledb, "subtitledb", false),
        GESTDOWN(R.string.subtitle_service_gestdown, "gestdown", false),
        SUBTIS(R.string.subtitle_service_subtis, "subtis", false),
        SUBDL(R.string.subtitle_service_subdl, "subdl", true),
        OPENSUBTITLES(R.string.subtitle_service_opensubtitles, "opensubtitles", true),
        SUBSOURCE(R.string.subtitle_service_subsource, "subsource", true);

        public final int label;
        public final boolean needsToken;
        private final String key;

        Service(int label, String key, boolean needsToken) {
            this.label = label;
            this.key = key;
            this.needsToken = needsToken;
        }

        public boolean supportsEpisodes() {
            return switch (this) {
                case XUNLEI, SUBTITLEDB, GESTDOWN, SUBDL, OPENSUBTITLES, SUBSOURCE -> true;
                case SHOOTER, ASSRT, SUBTIS -> false;
            };
        }

        private String preference(String field) {
            return "subtitle_service_" + key + "_" + field;
        }

        private boolean isTokenValid(String token) {
            if (needsToken && token.isEmpty()) return false;
            if (this == ASSRT || this == OPENSUBTITLES || this == SUBSOURCE) return token.chars().allMatch(value -> value >= 32 && value < 127);
            return true;
        }
    }

    public record Option(Service service, boolean enabled, String token) {
        public boolean isReady() {
            return enabled && service.isTokenValid(token);
        }

        @Override
        public String toString() {
            return service.name();
        }
    }
}
