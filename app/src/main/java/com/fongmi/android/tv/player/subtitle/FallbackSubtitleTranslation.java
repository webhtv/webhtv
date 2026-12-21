package com.fongmi.android.tv.player.subtitle;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

final class FallbackSubtitleTranslation implements SubtitleTranslationProvider {
    static final long MIN_ATTEMPT_MILLIS = 500L;
    private static final long MAX_RETRY_WAIT_MILLIS = 5_000L;

    private final List<Config> configs;
    private final SubtitleTranslationProvider provider;
    private final @Nullable Consumer<Service> onServiceChanged;
    private final TranslationFailureStreak failures = new TranslationFailureStreak();
    private int preferred;
    private @Nullable Config lastUsed;

    FallbackSubtitleTranslation(List<Config> configs, @Nullable Consumer<Service> onServiceChanged) {
        this(configs, new SubtitleTranslationServices.Router(), onServiceChanged);
    }

    FallbackSubtitleTranslation(List<Config> configs, SubtitleTranslationProvider provider,
            @Nullable Consumer<Service> onServiceChanged) {
        this.configs = Collections.unmodifiableList(new ArrayList<>(configs));
        this.provider = provider;
        this.onServiceChanged = onServiceChanged;
    }

    @Nullable
    Config active() {
        return preferred < configs.size() ? configs.get(preferred) : null;
    }

    @Nullable
    Config lastUsed() {
        return lastUsed != null ? lastUsed : active();
    }

    boolean hasCandidate() {
        return preferred < configs.size();
    }

    @Override
    public int batchSize(Config ignored) {
        Config config = active();
        return config == null ? 1 : provider.batchSize(config);
    }

    @Override
    public List<String> translate(Config ignored, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        if (texts == null || texts.isEmpty()) return List.of();
        IOException last = new IOException("No subtitle translation service available");
        if (cancellation.isLive()) {
            return translateLive(texts, language, cancellation, last);
        }
        return translateWhole(texts, language, cancellation, last);
    }

    private List<String> translateLive(List<String> texts, String language,
            TranslationCancellation cancellation, IOException last) throws IOException {
        int index = preferred;
        while (index < configs.size()) {
            cancellation.check();
            long remaining = cancellation.remainingMillis();
            if (remaining < MIN_ATTEMPT_MILLIS) break;
            Config config = configs.get(index);
            notifyService(config.service());
            boolean hasNext = index + 1 < configs.size();
            long budget = hasNext ? Math.max(MIN_ATTEMPT_MILLIS, remaining - MIN_ATTEMPT_MILLIS) : remaining;
            TranslationCancellation attempt = cancellation.limitedTo(budget);
            try {
                List<String> translated = translateAllBatches(config, texts, language, attempt);
                failures.recordSuccess(config.service());
                lastUsed = config;
                return translated;
            } catch (IOException error) {
                if (cancellation.isCancelled()) throw error;
                last = error;
                boolean exhausted = failures.recordFailure(config.service());
                if (error instanceof RateLimited || exhausted) {
                    preferred = Math.max(preferred, index + 1);
                }
                index++;
            }
        }
        throw last;
    }

    private List<String> translateWhole(List<String> texts, String language,
            TranslationCancellation cancellation, IOException last) throws IOException {
        while (preferred < configs.size()) {
            cancellation.check();
            Config config = configs.get(preferred);
            notifyService(config.service());
            try {
                List<String> translated = translateAllBatches(config, texts, language, cancellation);
                failures.recordSuccess(config.service());
                lastUsed = config;
                return translated;
            } catch (IOException error) {
                if (cancellation.isCancelled()) throw error;
                last = error;
                if (error instanceof RateLimited rateLimited) {
                    if (preferred + 1 < configs.size()) {
                        failures.recordFailure(config.service());
                        preferred++;
                    } else if (rateLimited.retryAfterMillis > 0 && rateLimited.retryAfterMillis <= MAX_RETRY_WAIT_MILLIS) {
                        boolean exhausted = failures.recordFailure(config.service());
                        if (exhausted) {
                            preferred++;
                        } else {
                            sleepCancellable(rateLimited.retryAfterMillis, cancellation);
                        }
                    } else {
                        preferred++;
                    }
                } else if (failures.recordFailure(config.service())) {
                    preferred++;
                }
            }
        }
        throw last;
    }

    private List<String> translateAllBatches(Config config, List<String> texts, String language,
            TranslationCancellation cancellation) throws IOException {
        int size = Math.max(1, provider.batchSize(config));
        List<String> translated = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i += size) {
            cancellation.check();
            List<String> batch = texts.subList(i, Math.min(texts.size(), i + size));
            List<String> values = translateSized(config, batch, language, cancellation);
            if (values == null || values.size() != batch.size()) throw NumberedSubtitleTranslations.invalid();
            for (String value : values) {
                if (value == null || value.trim().isEmpty()) throw NumberedSubtitleTranslations.invalid();
            }
            translated.addAll(values);
        }
        return translated;
    }

    private List<String> translateSized(Config config, List<String> batch, String language,
            TranslationCancellation cancellation) throws IOException {
        try {
            return provider.translate(config, batch, language, cancellation);
        } catch (PayloadTooLarge error) {
            if (batch.size() == 1) throw error;
            int middle = batch.size() / 2;
            List<String> result = new ArrayList<>(batch.size());
            result.addAll(translateSized(config, batch.subList(0, middle), language, cancellation));
            result.addAll(translateSized(config, batch.subList(middle, batch.size()), language, cancellation));
            return result;
        }
    }

    private void notifyService(Service service) {
        if (onServiceChanged != null) onServiceChanged.accept(service);
    }

    private static void sleepCancellable(long millis, TranslationCancellation cancellation) throws IOException {
        long end = System.nanoTime() + millis * 1_000_000L;
        while (true) {
            cancellation.check();
            long leftMs = (end - System.nanoTime()) / 1_000_000L;
            if (leftMs <= 0) return;
            try {
                Thread.sleep(Math.min(100L, leftMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Subtitle translation cancelled", e);
            }
        }
    }
}
