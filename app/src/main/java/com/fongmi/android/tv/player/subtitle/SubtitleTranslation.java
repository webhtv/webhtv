package com.fongmi.android.tv.player.subtitle;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Cue;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.github.catvod.utils.Path;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

public final class SubtitleTranslation {
    static final String PLAYER_ARCHIVE_SUBDIR = "subtitle/translation-player";

    public record Progress(int completed, int total) {}

    public record TranslatedTrack(File file, String mimeType, String label, String language) {}

    public interface Callback {
        void onProgress(Progress progress, @Nullable Service service);
        void onComplete(TranslatedTrack track);
        void onError(String message);
    }

    private final Supplier<List<Config>> configSupplier;
    private final SubtitleTranslationProvider provider;
    private final Supplier<SubtitleTranslationCache> cacheSupplier;
    private final ExecutorService executor;
    private final boolean ownsExecutor;
    private final AtomicLong generation = new AtomicLong();

    private final Object stateLock = new Object();
    private volatile boolean running;
    private volatile @Nullable Progress progress;
    private volatile @Nullable Service activeService;
    private @Nullable TranslationCancellation activeCancellation;
    private @Nullable SubtitleReader activeReader;

    public SubtitleTranslation() {
        this(SubtitleTranslationSetting::getReadyConfigs, new SubtitleTranslationServices.Router(),
                SubtitleTranslationCache::new, defaultExecutor(), true);
    }

    SubtitleTranslation(Supplier<List<Config>> configSupplier, SubtitleTranslationProvider provider,
            Supplier<SubtitleTranslationCache> cacheSupplier, ExecutorService executor) {
        this(configSupplier, provider, cacheSupplier, executor, false);
    }

    private SubtitleTranslation(Supplier<List<Config>> configSupplier, SubtitleTranslationProvider provider,
            Supplier<SubtitleTranslationCache> cacheSupplier, ExecutorService executor, boolean ownsExecutor) {
        this.configSupplier = configSupplier;
        this.provider = provider;
        this.cacheSupplier = cacheSupplier;
        this.executor = executor;
        this.ownsExecutor = ownsExecutor;
    }

    public void release() {
        cancel();
        if (ownsExecutor) executor.shutdownNow();
    }

    private static ExecutorService defaultExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "subtitle-translation");
            thread.setDaemon(true);
            return thread;
        });
    }

    public static boolean supports(@Nullable SubtitleSource source) {
        if (source == null || source.uri() == null) return false;
        if (isTranslatedUri(source.uri())) return false;
        if (!isSupportedMime(source.mimeType())) return false;
        return isSupportedUri(source.uri());
    }

    public static boolean isTranslatedUri(@Nullable Uri uri) {
        if (uri == null) return false;
        File local = SubtitleTranslationCache.toLocalFile(uri);
        if (local == null) return false;
        if (SubtitleTranslationCache.isWithinCanonicalDirectory(local, SubtitleTranslationCache.defaultRoot()) != null) {
            return true;
        }
        return App.get() != null
                && SubtitleTranslationCache.isWithinCanonicalDirectory(local, playerArchiveDir()) != null;
    }

    @Nullable
    static File playerArchiveDir() {
        if (App.get() == null) return null;
        try {
            return Path.cache(PLAYER_ARCHIVE_SUBDIR);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isSupportedMime(@Nullable String mime) {
        return MimeTypes.APPLICATION_SUBRIP.equals(mime)
                || MimeTypes.TEXT_VTT.equals(mime)
                || MimeTypes.TEXT_SSA.equals(mime)
                || MimeTypes.APPLICATION_TTML.equals(mime);
    }

    private static boolean isSupportedUri(Uri uri) {
        String scheme = uri.getScheme();
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) || "content".equalsIgnoreCase(scheme)) {
            return true;
        }
        return SubtitleTranslationCache.toLocalFile(uri) != null;
    }

    public boolean start(SubtitleSource source, String language, String label,
            BooleanSupplier isCurrent, Callback callback) {
        if (!supports(source) || language == null || language.trim().isEmpty() || isCurrent == null || callback == null) {
            return false;
        }
        List<Config> configs = configSupplier.get();
        if (configs == null || configs.isEmpty()) return false;
        String targetLanguage = language.trim();
        String effectiveLabel = (label == null || label.trim().isEmpty()) ? source.label() : label.trim();

        final long runId;
        final TranslationCancellation cancellation;
        final SubtitleReader reader;
        synchronized (stateLock) {
            cancelLocked();
            runId = generation.incrementAndGet();
            cancellation = new TranslationCancellation(false, () -> generation.get() == runId && isCurrent.getAsBoolean());
            reader = new SubtitleReader();
            activeCancellation = cancellation;
            activeReader = reader;
            running = true;
            progress = new Progress(0, 0);
            activeService = configs.get(0).service();
        }

        executor.execute(() -> runTranslation(runId, source, targetLanguage, effectiveLabel, configs, reader, cancellation, callback));
        return true;
    }

    private void runTranslation(long runId, SubtitleSource source, String language, String label,
            List<Config> configs, SubtitleReader reader, TranslationCancellation cancellation, Callback callback) {
        try {
            cancellation.check();
            byte[] sourceBytes = reader.read(source);
            cancellation.check();
            boolean ass = MimeTypes.TEXT_SSA.equals(source.mimeType());
            String outputMime = ass ? MimeTypes.TEXT_SSA : MimeTypes.TEXT_VTT;
            String extension = ass ? ".ass" : ".vtt";
            String formatTag = ass ? "ass" : "vtt";
            SubtitleTranslationCache cache = cacheSupplier.get();

            Config primary = configs.get(0).withResolvedModel();
            String primaryKey = SubtitleTranslationCache.key(primary.service(), primary.getModel(), language, formatTag, sourceBytes);
            try (SubtitleTranslationCache.PinnedFile cached = cache.getPinned(primaryKey, extension)) {
                if (cached != null) {
                    cancellation.check();
                    progress = new Progress(1, 1);
                    finishSuccess(runId, cached.file(), outputMime, label, language, callback);
                    return;
                }
            }

            FallbackSubtitleTranslation fallback = new FallbackSubtitleTranslation(configs, provider, service -> {
                if (generation.get() != runId || cancellation.isCancelled()) return;
                Service previous = activeService;
                activeService = service;
                Progress currentProgress = progress;
                if (service != previous && currentProgress != null) {
                    callback.onProgress(currentProgress, service);
                }
            });

            byte[] outputBytes;
            if (ass) {
                outputBytes = AssSubtitleTranslation.translate(sourceBytes, null, language, fallback, cancellation, p -> {
                    if (generation.get() != runId || cancellation.isCancelled()) return;
                    progress = p;
                    callback.onProgress(p, activeService);
                });
            } else {
                List<Cue> cues = loadCuesFromBytes(reader, sourceBytes, source.mimeType(), source.label());
                cancellation.check();
                TranslatedSubtitleWriter.Result result = TranslatedSubtitleWriter.translate(cues, null, language, fallback, cancellation, p -> {
                    if (generation.get() != runId || cancellation.isCancelled()) return;
                    progress = p;
                    callback.onProgress(p, activeService);
                });
                outputBytes = result.webVtt().getBytes(StandardCharsets.UTF_8);
            }
            cancellation.check();

            Config producing = fallback.lastUsed();
            if (producing == null) producing = primary;
            producing = producing.withResolvedModel();
            String cacheKey = SubtitleTranslationCache.key(producing.service(), producing.getModel(), language, formatTag, sourceBytes);
            try (SubtitleTranslationCache.PinnedFile written = cache.putPinned(cacheKey, extension, outputBytes)) {
                cancellation.check();
                finishSuccess(runId, written.file(), outputMime, label, language, callback);
            }
        } catch (IOException | RuntimeException error) {
            boolean shouldReport = clearIfCurrent(runId) && !cancellation.isCancelled();
            if (shouldReport) {
                String message = sanitizeError(error);
                callback.onError(message);
            }
        }
    }

    private void finishSuccess(long runId, File file, String mimeType, String label, String language, Callback callback) {
        if (!clearIfCurrent(runId)) return;
        callback.onComplete(new TranslatedTrack(file, mimeType, label, language));
    }

    private boolean clearIfCurrent(long runId) {
        synchronized (stateLock) {
            if (generation.get() != runId) return false;
            running = false;
            activeCancellation = null;
            activeReader = null;
            return true;
        }
    }

    private List<Cue> loadCuesFromBytes(SubtitleReader reader, byte[] bytes, String mimeType, String label) throws IOException {
        File cacheDir = App.get() != null ? App.get().getCacheDir() : null;
        File temp = cacheDir != null && cacheDir.isDirectory()
                ? File.createTempFile("subtitle-src-", ".sub", cacheDir)
                : File.createTempFile("subtitle-src-", ".sub");
        try {
            Files.write(temp.toPath(), bytes);
            SubtitleSource local = new SubtitleSource(Uri.fromFile(temp), mimeType, label);
            return reader.load(local);
        } finally {
            temp.delete();
        }
    }

    public void cancel() {
        synchronized (stateLock) {
            cancelLocked();
        }
    }

    private void cancelLocked() {
        generation.incrementAndGet();
        running = false;
        progress = null;
        activeService = null;
        if (activeReader != null) {
            activeReader.cancel();
            activeReader = null;
        }
        if (activeCancellation != null) {
            activeCancellation.cancel();
            activeCancellation = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    public @Nullable Progress getProgress() {
        return progress;
    }

    public @Nullable Service getActiveService() {
        return activeService;
    }

    static String sanitizeError(Throwable error) {
        if (error instanceof SubtitleTranslationProvider.RateLimited) return "Subtitle translation service rate limited";
        if (error instanceof java.net.SocketTimeoutException) return "Subtitle translation timed out";
        if (error instanceof SubtitleTranslationProvider.PayloadTooLarge) return "Subtitle text exceeds service limit";
        return "Subtitle translation failed";
    }
}
