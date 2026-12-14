package com.fongmi.android.tv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class AppStartupWarmupSourceTest {

    @Test
    public void applicationDoesNotWarmSubtitleProviders() throws Exception {
        String source = readSource();
        assertFalse(source.contains("SubtitleProviderRegistry"));
        assertFalse(source.contains("warmSubtitleProviders"));
    }

    @Test
    public void deviceIdentityWarmsOnTheBackgroundExecutor() throws Exception {
        String warmup = methodBody(readSource(), "private void warmDeviceIdentity()");
        assertTrue(warmup.contains("Task.execute(Device::warmIdentity);"));
        assertFalse(warmup.contains("Device.warmIdentity();"));
    }

    @Test
    public void onCreatePreservesStartupOrderBeforeDeferredCacheStart() throws Exception {
        String body = methodBody(readSource(), "public void onCreate()");
        int theme = body.indexOf("ThemeController.applyNightModeToApp();");
        int services = body.indexOf("resumeBackgroundServices();");
        int identity = body.indexOf("warmDeviceIdentity();");
        int badges = body.indexOf("warmMediaBadgePatterns();");
        int deferred = body.indexOf("post(() -> CacheScheduler.get().start(), 30_000L);");
        assertTrue(theme >= 0);
        assertTrue(services > theme);
        assertTrue(identity > services);
        assertTrue(badges > identity);
        assertTrue(deferred > badges);
    }

    private static String readSource() throws Exception {
        Path moduleRelative = Path.of("src", "main", "java", "com", "fongmi", "android", "tv", "App.java");
        Path path = Files.exists(moduleRelative) ? moduleRelative : Path.of("app").resolve(moduleRelative);
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("source is missing " + signature, start >= 0);
        int open = source.indexOf('{', start + signature.length());
        assertTrue("source is missing the body of " + signature, open > start);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char current = source.charAt(i);
            if (current == '{') depth++;
            else if (current == '}' && --depth == 0) return source.substring(start, i + 1);
        }
        throw new AssertionError("unclosed body for " + signature);
    }
}
