package com.fongmi.android.tv.player.subtitle;

import android.net.Uri;

import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;
import com.github.catvod.Init;
import com.github.catvod.utils.Path;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleTranslationEngineTest.TestApp.class)
public class SubtitleTranslationEngineTest {

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Before
    public void setup() {
        Init.set(RuntimeEnvironment.getApplication());
    }

    @Test
    public void numberedResponseValidatesKeysFencesDuplicatesMissingAndBlank() throws Exception {
        assertEquals(List.of("你好", "世界"), NumberedSubtitleTranslations.decode("{\"1\":\"你好\",\"2\":\"世界\"}", 2));
        assertEquals(List.of("你好"), NumberedSubtitleTranslations.decode("```json\n{\"1\":\"你好\"}\n```", 1));
        assertThrows(IOException.class, () -> NumberedSubtitleTranslations.decode("{\"1\":\"a\",\"1\":\"b\"}", 1));
        assertThrows(IOException.class, () -> NumberedSubtitleTranslations.decode("{\"1\":\"a\"}", 2));
        assertThrows(IOException.class, () -> NumberedSubtitleTranslations.decode("{\"01\":\"a\"}", 1));
        assertThrows(IOException.class, () -> NumberedSubtitleTranslations.decode("{\"1\":\"   \"}", 1));
        assertThrows(IOException.class, () -> NumberedSubtitleTranslations.decode("{\"1\":123}", 1));
        assertThrows(IOException.class, () -> NumberedSubtitleTranslations.decode("{\"1\":\"a\"}{\"2\":\"b\"}", 1));
    }

    @Test
    public void writerDeduplicatesBatchesEscapesArrowsAndReportsProgress() throws Exception {
        List<Integer> batchSizes = new ArrayList<>();
        List<SubtitleTranslation.Progress> progressEvents = new ArrayList<>();
        SubtitleTranslationProvider provider = new SubtitleTranslationProvider() {
            @Override public int batchSize(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config) { return 2; }
            @Override public List<String> translate(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config,
                    List<String> texts, String language, TranslationCancellation cancellation) {
                batchSizes.add(texts.size());
                return texts.stream().map(text -> "译:" + text).toList();
            }
        };
        List<SubtitleTimeline.Cue> cues = List.of(
                new SubtitleTimeline.Cue(4_000, 5_000, "Bye --> now\n\nSecond"),
                new SubtitleTimeline.Cue(1_250, 2_500, "Hello"),
                new SubtitleTimeline.Cue(3_000, 3_500, "Hello"),
                new SubtitleTimeline.Cue(6_000, 7_000, "Third"));

        TranslatedSubtitleWriter.Result result = TranslatedSubtitleWriter.translate(
                cues, null, "zh-CN", provider, new TranslationCancellation(), progressEvents::add);

        assertEquals(List.of(2, 1), batchSizes);
        assertEquals(4, result.completed());
        assertEquals(4, result.total());
        assertEquals(new SubtitleTranslation.Progress(0, 4), progressEvents.get(0));
        assertEquals(new SubtitleTranslation.Progress(4, 4), progressEvents.get(progressEvents.size() - 1));
        assertTrue(result.webVtt().startsWith("WEBVTT\n\n00:00:01.250 --> 00:00:02.500\n译:Hello\n\n"));
        assertTrue(result.webVtt().contains("00:00:04.000 --> 00:00:05.000\n译:Bye --&gt; now\nSecond\n\n"));
    }

    @Test
    public void failureStreakTriggersAfterThreeAndResetsOnSuccess() {
        TranslationFailureStreak streak = new TranslationFailureStreak();
        assertFalse(streak.recordFailure(Service.OPENAI));
        assertFalse(streak.recordFailure(Service.OPENAI));
        assertTrue(streak.recordFailure(Service.OPENAI));
        assertFalse(streak.recordFailure(Service.DEEPL));
        streak.recordSuccess(Service.OPENAI);
        assertFalse(streak.recordFailure(Service.OPENAI));
    }

    @Test
    public void fallbackSwitchesAfterThreeFailuresOrImmediateRateLimitAndSplitsOversizedBatch() throws Exception {
        var primary = new com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config(Service.OPENAI, "https://api.openai.com/v1", "k1", "gpt-4o-mini");
        var secondary = new com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config(Service.DEEPL, "https://api-free.deepl.com/v2/translate", "k2:fx", "");
        List<Service> switched = new ArrayList<>();
        AtomicInteger openAiCalls = new AtomicInteger();
        SubtitleTranslationProvider fake = new SubtitleTranslationProvider() {
            @Override public int batchSize(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config) { return 4; }
            @Override public List<String> translate(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config,
                    List<String> texts, String language, TranslationCancellation cancellation) throws IOException {
                if (config.service() == Service.OPENAI) {
                    openAiCalls.incrementAndGet();
                    throw new IOException("transient");
                }
                if (texts.size() > 2) throw new PayloadTooLarge();
                return texts.stream().map(t -> "D:" + t).toList();
            }
        };

        FallbackSubtitleTranslation fallback = new FallbackSubtitleTranslation(List.of(primary, secondary), fake, switched::add);
        List<String> out = fallback.translate(null, List.of("a", "b", "c"), "zh-CN", new TranslationCancellation());

        assertEquals(3, openAiCalls.get());
        assertEquals(List.of("D:a", "D:b", "D:c"), out);
        assertEquals(Service.DEEPL, fallback.active().service());
        assertTrue(switched.contains(Service.OPENAI) && switched.contains(Service.DEEPL));

        AtomicInteger rateLimitedCalls = new AtomicInteger();
        SubtitleTranslationProvider rlProvider = new SubtitleTranslationProvider() {
            @Override public int batchSize(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config) { return 4; }
            @Override public List<String> translate(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config,
                    List<String> texts, String language, TranslationCancellation cancellation) throws IOException {
                if (config.service() == Service.OPENAI) {
                    rateLimitedCalls.incrementAndGet();
                    throw new RateLimited(0);
                }
                return List.of("OK");
            }
        };
        FallbackSubtitleTranslation rlFallback = new FallbackSubtitleTranslation(List.of(primary, secondary), rlProvider, null);
        assertEquals(List.of("OK"), rlFallback.translate(null, List.of("hi"), "zh-CN", new TranslationCancellation()));
        assertEquals(1, rateLimitedCalls.get());
    }

    @Test
    public void fallbackLiveModeReservesBudgetForNextCandidate() throws Exception {
        var first = new com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config(Service.OPENAI, "https://api.openai.com/v1", "k1", "gpt-4o-mini");
        var second = new com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config(Service.DEEPL, "https://api-free.deepl.com/v2/translate", "k2:fx", "");
        List<Long> seenBudgets = new ArrayList<>();
        SubtitleTranslationProvider fake = new SubtitleTranslationProvider() {
            @Override public int batchSize(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config) { return 1; }
            @Override public List<String> translate(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config,
                    List<String> texts, String language, TranslationCancellation cancellation) throws IOException {
                seenBudgets.add(cancellation.remainingMillis());
                if (config.service() == Service.OPENAI) throw new IOException("slow");
                return List.of("ok");
            }
        };
        FallbackSubtitleTranslation fallback = new FallbackSubtitleTranslation(List.of(first, second), fake, null);
        TranslationCancellation live = new TranslationCancellation(true, () -> true);
        assertEquals(List.of("ok"), fallback.translate(null, List.of("hi"), "zh-CN", live));
        assertEquals(2, seenBudgets.size());
        assertTrue(seenBudgets.get(0) <= 2100);
        assertTrue(seenBudgets.get(1) >= FallbackSubtitleTranslation.MIN_ATTEMPT_MILLIS);
        assertEquals(Service.OPENAI, fallback.active().service());
    }

    @Test
    public void cacheUsesSha256KeyProtectsPinnedFileAndEvictsOldestUnpinned() throws Exception {
        File cacheDir = folder.newFolder("cache");
        SubtitleTranslationCache cache = new SubtitleTranslationCache(cacheDir, 1024, 2);
        String k1 = SubtitleTranslationCache.key(Service.OPENAI, "m1", "zh-CN", "vtt", "a".getBytes(StandardCharsets.UTF_8));
        String k2 = SubtitleTranslationCache.key(Service.OPENAI, "m2", "zh-CN", "vtt", "a".getBytes(StandardCharsets.UTF_8));
        String k3 = SubtitleTranslationCache.key(Service.DEEPL, "m1", "zh-CN", "vtt", "a".getBytes(StandardCharsets.UTF_8));
        assertNotEquals(k1, k2);
        assertNotEquals(k1, k3);
        assertEquals(64, k1.length());

        SubtitleTranslationCache.PinnedFile p1 = cache.putPinned(k1, ".vtt", "WEBVTT\n\n1".getBytes(StandardCharsets.UTF_8));
        p1.file().setLastModified(1000L);
        try (SubtitleTranslationCache.PinnedFile p2 = cache.putPinned(k2, ".vtt", "WEBVTT\n\n2".getBytes(StandardCharsets.UTF_8))) {
            p2.file().setLastModified(2000L);
        }
        try (SubtitleTranslationCache.PinnedFile p3 = cache.putPinned(k3, ".vtt", "WEBVTT\n\n3".getBytes(StandardCharsets.UTF_8))) {
            assertTrue(p1.file().exists());
            assertTrue(p3.file().exists());
            assertFalse(new File(cacheDir, k2 + ".vtt").exists());
        }
        p1.close();
    }

    @Test
    public void supportsValidatesSchemeMimeAndBothCanonicalTranslatedDirsWithoutMediaItemId() throws Exception {
        File userFile = folder.newFile("movie.srt");
        assertTrue(SubtitleTranslation.supports(new SubtitleSource(Uri.fromFile(userFile), MimeTypes.APPLICATION_SUBRIP, "SRT")));
        assertTrue(SubtitleTranslation.supports(new SubtitleSource(Uri.parse(userFile.getAbsolutePath()), MimeTypes.TEXT_VTT, "VTT")));
        assertTrue(SubtitleTranslation.supports(new SubtitleSource(Uri.parse("https://example.test/a.ass"), MimeTypes.TEXT_SSA, "ASS")));
        assertTrue(SubtitleTranslation.supports(new SubtitleSource(Uri.parse("content://authority/sub/1"), MimeTypes.APPLICATION_TTML, "TTML")));

        assertFalse(SubtitleTranslation.supports(null));
        assertFalse(SubtitleTranslation.supports(new SubtitleSource(Uri.fromFile(userFile), MimeTypes.APPLICATION_PGS, "PGS")));
        assertFalse(SubtitleTranslation.supports(new SubtitleSource(Uri.parse("ftp://example.test/a.srt"), MimeTypes.APPLICATION_SUBRIP, "FTP")));
        assertFalse(SubtitleTranslation.supports(new SubtitleSource(Uri.parse("relative.srt"), MimeTypes.APPLICATION_SUBRIP, "REL")));

        File engineCacheDir = SubtitleTranslationCache.defaultRoot();
        assertNotNull(engineCacheDir);
        engineCacheDir.mkdirs();
        File engineCached = new File(engineCacheDir, "abc123.vtt");
        Files.writeString(engineCached.toPath(), "WEBVTT\n");
        assertTrue(SubtitleTranslation.isTranslatedUri(Uri.fromFile(engineCached)));
        assertTrue(SubtitleTranslation.isTranslatedUri(Uri.parse(engineCached.getAbsolutePath())));
        assertFalse(SubtitleTranslation.supports(new SubtitleSource(Uri.fromFile(engineCached), MimeTypes.TEXT_VTT, "Cached")));

        File archiveDir = Path.cache(SubtitleTranslation.PLAYER_ARCHIVE_SUBDIR);
        archiveDir.mkdirs();
        File playerCopy = new File(archiveDir, "track-copy.vtt");
        Files.writeString(playerCopy.toPath(), "WEBVTT\n");
        assertTrue(SubtitleTranslation.isTranslatedUri(Uri.fromFile(playerCopy)));
        assertTrue(SubtitleTranslation.isTranslatedUri(Uri.parse(playerCopy.getAbsolutePath())));
        assertFalse(SubtitleTranslation.supports(new SubtitleSource(Uri.fromFile(playerCopy), MimeTypes.TEXT_VTT, "Copied")));

        File userSameBasename = folder.newFile("abc123.vtt");
        assertFalse(SubtitleTranslation.isTranslatedUri(Uri.fromFile(userSameBasename)));
        assertTrue(SubtitleTranslation.supports(new SubtitleSource(Uri.fromFile(userSameBasename), MimeTypes.TEXT_VTT, "User")));
    }

    @Test
    public void wholeTrackTranslatesCachesAndReusesWithoutSecondProviderCall() throws Exception {
        File srtFile = folder.newFile("sample.srt");
        Files.writeString(srtFile.toPath(), "1\n00:00:01,000 --> 00:00:02,000\nHello\n\n2\n00:00:03,000 --> 00:00:04,000\nHello\n");
        SubtitleSource source = new SubtitleSource(Uri.fromFile(srtFile), MimeTypes.APPLICATION_SUBRIP, "English");
        File cacheDir = folder.newFolder("whole-cache");
        var cfg = new com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config(Service.OPENAI, "https://api.openai.com/v1", "k", "gpt-4o-mini");
        AtomicInteger providerCalls = new AtomicInteger();
        SubtitleTranslationProvider fake = new SubtitleTranslationProvider() {
            @Override public int batchSize(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config) { return 8; }
            @Override public List<String> translate(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config,
                    List<String> texts, String language, TranslationCancellation cancellation) {
                providerCalls.incrementAndGet();
                return texts.stream().map(t -> "中文:" + t).toList();
            }
        };
        var executor = Executors.newSingleThreadExecutor();
        try {
            SubtitleTranslation engine = new SubtitleTranslation(() -> List.of(cfg), fake,
                    () -> new SubtitleTranslationCache(cacheDir, 64 * 1024, 16), executor);
            CountDownLatch done1 = new CountDownLatch(1);
            AtomicReference<SubtitleTranslation.TranslatedTrack> track1 = new AtomicReference<>();
            assertTrue(engine.start(source, "zh-CN", "English", () -> true, new SubtitleTranslation.Callback() {
                @Override public void onProgress(SubtitleTranslation.Progress progress, Service service) {}
                @Override public void onComplete(SubtitleTranslation.TranslatedTrack track) { track1.set(track); done1.countDown(); }
                @Override public void onError(String message) { fail(message); }
            }));
            assertTrue(done1.await(5, TimeUnit.SECONDS));
            assertNotNull(track1.get());
            assertEquals(MimeTypes.TEXT_VTT, track1.get().mimeType());
            assertEquals(1, providerCalls.get());
            String vtt = Files.readString(track1.get().file().toPath());
            assertTrue(vtt.startsWith("WEBVTT\n\n"));
            assertTrue(vtt.contains("中文:Hello"));

            CountDownLatch done2 = new CountDownLatch(1);
            AtomicReference<SubtitleTranslation.TranslatedTrack> track2 = new AtomicReference<>();
            assertTrue(engine.start(source, "zh-CN", "English", () -> true, new SubtitleTranslation.Callback() {
                @Override public void onProgress(SubtitleTranslation.Progress progress, Service service) {}
                @Override public void onComplete(SubtitleTranslation.TranslatedTrack track) { track2.set(track); done2.countDown(); }
                @Override public void onError(String message) { fail(message); }
            }));
            assertTrue(done2.await(5, TimeUnit.SECONDS));
            assertEquals(1, providerCalls.get());
            assertEquals(track1.get().file(), track2.get().file());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void wholeTrackPreservesAssFormatAndSupportsMidFlightCancel() throws Exception {
        File assFile = folder.newFile("movie.ass");
        String ass = "[Script Info]\nScriptType: v4.00+\n[Events]\n"
                + "Format: Layer, Start, End, Style, Text\n"
                + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,{\\i1}Hello\\Nworld\n";
        Files.writeString(assFile.toPath(), ass);
        SubtitleSource source = new SubtitleSource(Uri.fromFile(assFile), MimeTypes.TEXT_SSA, "ASS");
        File cacheDir = folder.newFolder("ass-cache");
        var cfg = new com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config(Service.OPENAI, "https://api.openai.com/v1", "k", "gpt-4o-mini");
        SubtitleTranslationProvider fake = new SubtitleTranslationProvider() {
            @Override public int batchSize(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config) { return 8; }
            @Override public List<String> translate(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config,
                    List<String> texts, String language, TranslationCancellation cancellation) {
                return texts.stream().map(t -> "Hello".equals(t) ? "你好" : "世界").toList();
            }
        };
        var executor = Executors.newSingleThreadExecutor();
        try {
            SubtitleTranslation engine = new SubtitleTranslation(() -> List.of(cfg), fake,
                    () -> new SubtitleTranslationCache(cacheDir, 64 * 1024, 16), executor);
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<SubtitleTranslation.TranslatedTrack> track = new AtomicReference<>();
            assertTrue(engine.start(source, "zh-CN", "ASS", () -> true, new SubtitleTranslation.Callback() {
                @Override public void onProgress(SubtitleTranslation.Progress progress, Service service) {}
                @Override public void onComplete(SubtitleTranslation.TranslatedTrack t) { track.set(t); done.countDown(); }
                @Override public void onError(String message) { fail(message); }
            }));
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(MimeTypes.TEXT_SSA, track.get().mimeType());
            assertTrue(track.get().file().getName().endsWith(".ass"));
            String out = Files.readString(track.get().file().toPath());
            assertTrue(out.contains("{\\i1}你好\\N世界"));

            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch cancelled = new CountDownLatch(1);
            SubtitleTranslationProvider blocking = new SubtitleTranslationProvider() {
                @Override public int batchSize(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config) { return 8; }
                @Override public List<String> translate(com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config config,
                        List<String> texts, String language, TranslationCancellation cancellation) throws IOException {
                    started.countDown();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    while (System.nanoTime() < deadline) {
                        if (cancellation.isCancelled()) {
                            cancelled.countDown();
                            throw new IOException("cancelled");
                        }
                        try { Thread.sleep(10); } catch (InterruptedException ignored) { break; }
                    }
                    return texts;
                }
            };
            File cacheDir2 = folder.newFolder("ass-cache-2");
            SubtitleTranslation engine2 = new SubtitleTranslation(() -> List.of(cfg), blocking,
                    () -> new SubtitleTranslationCache(cacheDir2, 64 * 1024, 16), executor);
            assertTrue(engine2.start(source, "ja", "ASS", () -> true, new SubtitleTranslation.Callback() {
                @Override public void onProgress(SubtitleTranslation.Progress progress, Service service) {}
                @Override public void onComplete(SubtitleTranslation.TranslatedTrack t) { fail("should not complete"); }
                @Override public void onError(String message) { fail("cancelled run must not report error: " + message); }
            }));
            assertTrue(started.await(3, TimeUnit.SECONDS));
            engine2.cancel();
            assertFalse(engine2.isRunning());
            assertTrue(cancelled.await(3, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void webVttEscapesMarkupAndNullsFromTranslatedDialogue() {
        assertEquals("&lt;hello&gt; &amp; --&gt; end",
                TranslatedSubtitleWriter.sanitizeCueText("<hello> & --> \0end"));
    }

    @Test
    public void errorsNeverExposeArbitraryProviderPayloads() {
        assertFalse(SubtitleTranslation.sanitizeError(new IOException("Subtitle or api-key shown")).contains("api-key"));
    }
}
