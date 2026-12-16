package com.fongmi.android.tv.setting;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.LruCache;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okio.ByteString;

public final class TranslationModelCatalog {

    private static final long REFRESH_INTERVAL = TimeUnit.HOURS.toMillis(24);
    private static final long RETRY_INTERVAL = TimeUnit.MINUTES.toMillis(15);
    private static final Snapshot EMPTY = new Snapshot(List.of(), 0, false);

    // Keep platform TLS verification for requests carrying provider keys.
    private static final class Default {
        private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false)
                .callTimeout(12, TimeUnit.SECONDS).build();
        private static final TranslationModelCatalog INSTANCE = new TranslationModelCatalog(
                CLIENT, CLIENT.dispatcher().executorService(), System::currentTimeMillis);
    }

    private final Call.Factory calls;
    private final Executor executor;
    private final LongSupplier clock;
    private final LruCache<String, Snapshot> cache = new LruCache<>(16);
    private final Map<String, List<Runnable>> pending = new HashMap<>();
    private final Map<Service, String> latest = new EnumMap<>(Service.class);

    TranslationModelCatalog(Call.Factory calls, Executor executor, LongSupplier clock) {
        this.calls = calls;
        this.executor = executor;
        this.clock = clock;
    }

    public static List<String> getModels(Config config) {
        return Default.INSTANCE.models(config);
    }

    public static void refresh(Config config, Runnable onUpdated) {
        Default.INSTANCE.requestRefresh(config, onUpdated);
    }

    synchronized List<String> models(Config config) {
        HttpUrl url = TranslationModelSource.url(config);
        if (url == null) return config.service().getModels();
        Snapshot snapshot = snapshot(config.service(), fingerprint(config, url));
        LinkedHashSet<String> models = new LinkedHashSet<>(snapshot.models());
        models.addAll(config.service().getModels());
        return List.copyOf(models);
    }

    void requestRefresh(Config config, @Nullable Runnable onUpdated) {
        HttpUrl url = TranslationModelSource.url(config);
        if (url == null) return;
        String source = fingerprint(config, url);
        synchronized (this) {
            latest.put(config.service(), source);
            List<Runnable> listeners = pending.get(source);
            if (listeners != null) {
                if (onUpdated != null) listeners.add(onUpdated);
                return;
            }
            Snapshot previous = snapshot(config.service(), source);
            long age = clock.getAsLong() - previous.checked();
            if (previous != EMPTY && age >= 0 && age < (previous.failed() ? RETRY_INTERVAL : REFRESH_INTERVAL)) return;
            listeners = new ArrayList<>();
            if (onUpdated != null) listeners.add(onUpdated);
            pending.put(source, listeners);
        }
        executor.execute(() -> refreshSource(config, source));
    }

    private void refreshSource(Config config, String source) {
        List<String> models;
        try {
            models = TranslationModelSource.fetch(calls, config);
        } catch (IOException | JSONException | RuntimeException ignored) {
            models = null;
        }
        List<Runnable> listeners = complete(config.service(), source, models);
        if (!listeners.isEmpty()) App.post(() -> listeners.forEach(Runnable::run));
    }

    private synchronized List<Runnable> complete(Service service, String source, @Nullable List<String> models) {
        List<Runnable> listeners = pending.remove(source);
        Snapshot previous = snapshot(service, source);
        Snapshot updated = new Snapshot(models == null ? previous.models() : models, clock.getAsLong(), models == null);
        cache.put(source, updated);
        if (!source.equals(latest.get(service))) return List.of();
        String prefix = preferencePrefix(service);
        preferences().edit().putString(prefix + "source", source)
                .putString(prefix + "models", new JSONArray(updated.models()).toString())
                .putLong(prefix + "checked", updated.checked()).putBoolean(prefix + "failed", updated.failed()).apply();
        return previous.models().equals(updated.models()) ? List.of() : listeners;
    }

    private Snapshot snapshot(Service service, String source) {
        Snapshot cached = cache.get(source);
        if (cached != null) return cached;
        String prefix = preferencePrefix(service);
        SharedPreferences prefs = preferences();
        try {
            if (!source.equals(prefs.getString(prefix + "source", ""))) return EMPTY;
            JSONArray values = new JSONArray(prefs.getString(prefix + "models", "[]"));
            List<String> models = new ArrayList<>();
            for (int i = 0; i < values.length(); i++) models.add(values.getString(i));
            Snapshot loaded = new Snapshot(List.copyOf(models), prefs.getLong(prefix + "checked", 0), prefs.getBoolean(prefix + "failed", false));
            cache.put(source, loaded);
            return loaded;
        } catch (JSONException | ClassCastException ignored) {
            return EMPTY;
        }
    }

    private static String fingerprint(Config config, HttpUrl url) {
        return ByteString.encodeUtf8(config.service().name() + "\n" + url + "\n" + config.key()).sha256().hex();
    }

    private static String preferencePrefix(Service service) {
        return "subtitle_translation_" + service.name() + "_";
    }

    private static SharedPreferences preferences() {
        return App.get().getSharedPreferences("subtitle_translation_models", Context.MODE_PRIVATE);
    }

    private record Snapshot(List<String> models, long checked, boolean failed) {
    }
}
