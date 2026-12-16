package com.fongmi.android.tv.player.subtitle;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class LiveSubtitleTranslation {
    private static final int MAX_CACHE_ENTRIES = 256;

    private final Supplier<List<Config>> configSupplier;
    private final SubtitleTranslationProvider provider;
    private final ExecutorService executor;
    private final boolean ownsExecutor;
    private final AtomicLong sessionIds = new AtomicLong();
    private final AtomicLong requestIds = new AtomicLong();
    private final Object lock = new Object();
    private final Map<String, String> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_CACHE_ENTRIES;
        }
    };

    private volatile boolean running;
    private volatile @Nullable String language;
    private volatile @Nullable Service activeService;

    private @Nullable BooleanSupplier isCurrent;
    private @Nullable Supplier<String> input;
    private @Nullable Consumer<String> output;
    private @Nullable Runnable onStateChanged;
    private @Nullable Consumer<String> onError;
    private @Nullable FallbackSubtitleTranslation fallback;
    private @Nullable TranslationCancellation activeRequest;
    private @Nullable String lastKey;

    public LiveSubtitleTranslation() {
        this(SubtitleTranslationSetting::getReadyConfigs, new SubtitleTranslationServices.Router(), defaultExecutor(), true);
    }

    LiveSubtitleTranslation(Supplier<List<Config>> configSupplier, SubtitleTranslationProvider provider,
            ExecutorService executor) {
        this(configSupplier, provider, executor, false);
    }

    private LiveSubtitleTranslation(Supplier<List<Config>> configSupplier, SubtitleTranslationProvider provider,
            ExecutorService executor, boolean ownsExecutor) {
        this.configSupplier = configSupplier;
        this.provider = provider;
        this.executor = executor;
        this.ownsExecutor = ownsExecutor;
    }

    public void release() {
        cancel();
        if (ownsExecutor) executor.shutdownNow();
    }

    private static ExecutorService defaultExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "live-subtitle-translation");
            thread.setDaemon(true);
            return thread;
        });
    }

    public boolean start(String language, BooleanSupplier isCurrent, Supplier<String> input,
            Consumer<String> output, @Nullable Runnable onStateChanged, @Nullable Consumer<String> onError) {
        if (language == null || language.trim().isEmpty() || isCurrent == null || input == null || output == null) {
            return false;
        }
        if (!isCurrent.getAsBoolean()) return false;
        List<Config> configs = configSupplier.get();
        if (configs == null || configs.isEmpty()) return false;
        String targetLanguage = language.trim();
        final long sessionId;
        synchronized (lock) {
            cancelLocked(false);
            sessionId = sessionIds.incrementAndGet();
            this.running = true;
            this.language = targetLanguage;
            this.activeService = configs.get(0).service();
            this.isCurrent = isCurrent;
            this.input = input;
            this.output = output;
            this.onStateChanged = onStateChanged;
            this.onError = onError;
            this.lastKey = null;
            this.fallback = new FallbackSubtitleTranslation(configs, provider, service -> {
                Runnable stateCb = null;
                synchronized (lock) {
                    if (sessionIds.get() != sessionId || !running) return;
                    if (activeService != service) {
                        activeService = service;
                        stateCb = this.onStateChanged;
                    }
                }
                if (stateCb != null) stateCb.run();
            });
        }
        if (onStateChanged != null) onStateChanged.run();
        onInputChanged();
        return true;
    }

    public boolean setLanguage(String language) {
        if (language == null || language.trim().isEmpty()) return false;
        String target = language.trim();
        Runnable stateCb;
        synchronized (lock) {
            if (!running) return false;
            if (target.equals(this.language)) return true;
            this.language = target;
            this.lastKey = null;
            cancelActiveRequestLocked();
            stateCb = this.onStateChanged;
        }
        if (stateCb != null) stateCb.run();
        onInputChanged();
        return true;
    }

    public void onInputChanged() {
        final long sessionId;
        final BooleanSupplier currentCheck;
        final Supplier<String> inputSupplier;
        final Consumer<String> outputConsumer;
        final String targetLanguage;
        synchronized (lock) {
            if (!running) return;
            sessionId = sessionIds.get();
            currentCheck = this.isCurrent;
            inputSupplier = this.input;
            outputConsumer = this.output;
            targetLanguage = this.language;
        }
        if (currentCheck == null || !currentCheck.getAsBoolean()) {
            stopFromAutoExpiry(sessionId);
            return;
        }
        String raw = inputSupplier == null ? "" : inputSupplier.get();
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            synchronized (lock) {
                if (sessionIds.get() != sessionId || !running) return;
                cancelActiveRequestLocked();
                lastKey = null;
            }
            if (outputConsumer != null) outputConsumer.accept("");
            return;
        }
        String cacheKey = targetLanguage + "\0" + text;
        String cached;
        long reqId = 0;
        TranslationCancellation cancellation = null;
        FallbackSubtitleTranslation runner = null;
        synchronized (lock) {
            if (sessionIds.get() != sessionId || !running) return;
            if (cacheKey.equals(lastKey)) return;
            cached = cache.get(cacheKey);
            cancelActiveRequestLocked();
            lastKey = cacheKey;
            if (cached == null) {
                runner = this.fallback;
                if (runner == null) return;
                reqId = requestIds.incrementAndGet();
                final long capturedReqId = reqId;
                cancellation = new TranslationCancellation(true,
                        () -> sessionIds.get() == sessionId && requestIds.get() == capturedReqId && currentCheck.getAsBoolean());
                activeRequest = cancellation;
            }
        }
        if (cached != null) {
            if (outputConsumer != null) outputConsumer.accept(cached);
            return;
        }
        if (outputConsumer != null) outputConsumer.accept("");
        final long submittedReqId = reqId;
        final FallbackSubtitleTranslation submittedRunner = runner;
        final TranslationCancellation submittedCancellation = cancellation;
        executor.execute(() -> translateCue(sessionId, submittedReqId, cacheKey, text, targetLanguage,
                currentCheck, submittedRunner, submittedCancellation));
    }

    private void translateCue(long sessionId, long reqId, String cacheKey, String text, String targetLanguage,
            BooleanSupplier currentCheck, FallbackSubtitleTranslation runner, TranslationCancellation cancellation) {
        if (!currentCheck.getAsBoolean()) {
            stopFromAutoExpiry(sessionId);
            return;
        }
        try {
            cancellation.check();
            List<String> translated = runner.translate(null, List.of(text), targetLanguage, cancellation);
            cancellation.check();
            if (translated == null || translated.size() != 1 || translated.get(0) == null || translated.get(0).trim().isEmpty()) {
                throw NumberedSubtitleTranslations.invalid();
            }
            String result = translated.get(0).trim();
            Consumer<String> outputConsumer = null;
            synchronized (lock) {
                cache.put(cacheKey, result);
                if (sessionIds.get() == sessionId && requestIds.get() == reqId && running && currentCheck.getAsBoolean()) {
                    outputConsumer = this.output;
                }
            }
            if (outputConsumer != null) outputConsumer.accept(result);
        } catch (IOException | RuntimeException error) {
            if (!currentCheck.getAsBoolean()) {
                stopFromAutoExpiry(sessionId);
                return;
            }
            if (cancellation.isCancelled()) return;
            Consumer<String> errorConsumer = null;
            Runnable stateCb = null;
            synchronized (lock) {
                if (sessionIds.get() == sessionId && requestIds.get() == reqId && running) {
                    if (cacheKey.equals(lastKey)) lastKey = null;
                    errorConsumer = this.onError;
                    if (!runner.hasCandidate()) {
                        cancelLocked(false);
                        stateCb = this.onStateChanged;
                    }
                }
            }
            if (errorConsumer != null) errorConsumer.accept(SubtitleTranslation.sanitizeError(error));
            if (stateCb != null) stateCb.run();
        }
    }

    private void stopFromAutoExpiry(long sessionId) {
        Consumer<String> outputConsumer = null;
        Runnable stateCb = null;
        synchronized (lock) {
            if (sessionIds.get() != sessionId || !running) return;
            outputConsumer = this.output;
            stateCb = this.onStateChanged;
            cancelLocked(false);
        }
        if (outputConsumer != null) outputConsumer.accept("");
        if (stateCb != null) stateCb.run();
    }

    public void cancel() {
        synchronized (lock) {
            cancelLocked(true);
        }
    }

    private void cancelLocked(boolean clearCallbacks) {
        sessionIds.incrementAndGet();
        cancelActiveRequestLocked();
        running = false;
        language = null;
        activeService = null;
        lastKey = null;
        fallback = null;
        if (clearCallbacks) {
            isCurrent = null;
            input = null;
            output = null;
            onStateChanged = null;
            onError = null;
        }
    }

    private void cancelActiveRequestLocked() {
        requestIds.incrementAndGet();
        if (activeRequest != null) {
            activeRequest.cancel();
            activeRequest = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    public @Nullable String getLanguage() {
        return language;
    }

    public @Nullable Service getActiveService() {
        return activeService;
    }
}
