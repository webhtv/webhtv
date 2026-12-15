package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class LiveSubtitleTranslationTest {

    @Test
    public void cachesRepeatedCueSwitchesLanguageAndStopsWhenNotCurrent() throws Exception {
        Config cfg = new Config(Service.OPENAI, "https://api.openai.com/v1", "k", "gpt-4o-mini");
        AtomicInteger calls = new AtomicInteger();
        SubtitleTranslationProvider provider = new SubtitleTranslationProvider() {
            @Override public int batchSize(Config config) { return 1; }
            @Override public List<String> translate(Config config, List<String> texts, String language, TranslationCancellation cancellation) {
                calls.incrementAndGet();
                return List.of(language + ":" + texts.get(0));
            }
        };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            LiveSubtitleTranslation live = new LiveSubtitleTranslation(() -> List.of(cfg), provider, executor);
            AtomicBoolean current = new AtomicBoolean(true);
            AtomicReference<String> cue = new AtomicReference<>("Hello");
            List<String> outputs = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch first = new CountDownLatch(1);
            CountDownLatch langChanged = new CountDownLatch(1);
            AtomicInteger stateChanges = new AtomicInteger();

            assertTrue(live.start("zh-CN", current::get, cue::get, value -> {
                outputs.add(value);
                if ("zh-CN:Hello".equals(value)) first.countDown();
                if ("ja:Hello".equals(value)) langChanged.countDown();
            }, stateChanges::incrementAndGet, err -> fail(err)));
            assertTrue(first.await(3, TimeUnit.SECONDS));
            assertEquals(1, calls.get());

            cue.set("");
            live.onInputChanged();
            cue.set("Hello");
            live.onInputChanged();
            assertEquals(1, calls.get());
            assertEquals("zh-CN:Hello", outputs.get(outputs.size() - 1));

            assertTrue(live.setLanguage("ja"));
            assertEquals("ja", live.getLanguage());
            assertTrue(langChanged.await(3, TimeUnit.SECONDS));
            assertEquals(2, calls.get());

            current.set(false);
            cue.set("Next");
            live.onInputChanged();
            assertFalse(live.isRunning());
            assertNull(live.getLanguage());
            assertEquals("", outputs.get(outputs.size() - 1));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void newCueCancelsInFlightRequestImmediately() throws Exception {
        Config cfg = new Config(Service.OPENAI, "https://api.openai.com/v1", "k", "gpt-4o-mini");
        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch slowCancelled = new CountDownLatch(1);
        CountDownLatch secondDelivered = new CountDownLatch(1);
        SubtitleTranslationProvider provider = new SubtitleTranslationProvider() {
            @Override public int batchSize(Config config) { return 1; }
            @Override public List<String> translate(Config config, List<String> texts, String language, TranslationCancellation cancellation) throws IOException {
                if ("Slow".equals(texts.get(0))) {
                    slowStarted.countDown();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    while (System.nanoTime() < deadline) {
                        if (cancellation.isCancelled()) {
                            slowCancelled.countDown();
                            throw new IOException("cancelled");
                        }
                        try { Thread.sleep(10); } catch (InterruptedException ignored) { break; }
                    }
                    return List.of("STALE");
                }
                return List.of("FRESH");
            }
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            LiveSubtitleTranslation live = new LiveSubtitleTranslation(() -> List.of(cfg), provider, executor);
            AtomicReference<String> cue = new AtomicReference<>("Slow");
            List<String> outputs = Collections.synchronizedList(new ArrayList<>());
            assertTrue(live.start("zh-CN", () -> true, cue::get, value -> {
                outputs.add(value);
                if ("FRESH".equals(value)) secondDelivered.countDown();
            }, null, err -> fail(err)));
            assertTrue(slowStarted.await(3, TimeUnit.SECONDS));

            cue.set("Fast");
            live.onInputChanged();
            assertTrue(slowCancelled.await(3, TimeUnit.SECONDS));
            assertTrue(secondDelivered.await(3, TimeUnit.SECONDS));
            assertFalse(outputs.contains("STALE"));
            live.cancel();
            assertFalse(live.isRunning());
        } finally {
            executor.shutdownNow();
        }
    }
}
