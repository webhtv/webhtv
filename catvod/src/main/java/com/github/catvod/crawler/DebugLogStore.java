package com.github.catvod.crawler;

import android.os.SystemClock;

import com.github.catvod.Init;
import com.github.catvod.crawler.diagnostics.DiagnosticEvent;
import com.github.catvod.crawler.diagnostics.DiagnosticLogBuffer;
import com.github.catvod.crawler.diagnostics.RollingDiagnosticFile;
import com.github.catvod.crawler.diagnostics.JournaledDiagnosticFile;
import com.github.catvod.crawler.diagnostics.InMemoryDiagnosticFile;
import com.github.catvod.crawler.diagnostics.DiagnosticCategories;
import com.github.catvod.crawler.diagnostics.DiagnosticText;
import com.github.catvod.utils.Prefers;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class DebugLogStore {
    private static final String PREF_ENABLED = "debug_log";
    private static final String PREF_VERBOSE = "debug_log_verbose";
    private static volatile boolean enabled;
    private static volatile boolean verbose;
    private static volatile DiagnosticLogBuffer buffer;
    private static final String PREF_CATEGORIES = "debug_log_categories";
    private static volatile int categories = DiagnosticCategories.ALL;
    private static boolean crashHandlerInstalled;
    private static volatile boolean crashSession;
    private static volatile boolean crashSessionTemporary;

    public static boolean isEnabled() { return enabled; }
    public static boolean isVerbose() { return enabled && verbose; }
    public static synchronized void setVerbose(boolean value) {
        verbose = value;
        Prefers.put(PREF_VERBOSE, value);
        if (enabled) beginCollection(value ? "verbose-on" : "verbose-off");
    }
    public static int categories() { return categories; }
    public static boolean categoryEnabled(DiagnosticCategories.Category category) {
        return enabled && DiagnosticCategories.accepts(categories, category);
    }
    public static boolean acceptsEvent(String name) {
        return enabled && (categories == DiagnosticCategories.ALL || name.startsWith("mpv.")
                || DiagnosticCategories.accepts(categories, DiagnosticCategories.event(name)));
    }
    public static boolean acceptsTag(String tag) {
        return enabled && (categories == DiagnosticCategories.ALL || DiagnosticCategories.accepts(categories, DiagnosticCategories.text(tag)));
    }
    public static synchronized void setCategory(DiagnosticCategories.Category category, boolean value) {
        categories = value ? categories | category.bit : categories & ~category.bit;
        Prefers.put(PREF_CATEGORIES, categories);
        logCategories("category-changed");
    }
    private static void logCategories(String reason) {
        event(new DiagnosticEvent("diag.session.begin", "none", "process", 0, 0)
                .observed("reason", reason).observed("config", DiagnosticCategories.summary(categories))
                .observed("mode", "full-selected-categories").pin("diagnostic-categories"));
    }

    private static synchronized DiagnosticLogBuffer create() {
        if (buffer == null) {
            DiagnosticLogBuffer.Limits limits = DiagnosticLogBuffer.Limits.standard();
            // 时间线放在 filesDir：装新包、系统清缓存都不会动它，下载才拿得到上一轮的完整内容。
            // cacheDir 只作为旧版本的迁移来源（RollingDiagnosticFile 会把遗留分段搬过来）。
            buffer = new DiagnosticLogBuffer(limits, new com.github.catvod.crawler.diagnostics.IncidentDiagnosticFile(new JournaledDiagnosticFile(
                    new RollingDiagnosticFile(Init.context().getFilesDir(), Init.context().getCacheDir(), limits), Init.context().getFilesDir()), Init.context().getCacheDir()),
                    clock());
            installCrashHandler();
        }
        return buffer;
    }

    private static DiagnosticLogBuffer.Clock clock() {
        return new DiagnosticLogBuffer.Clock() {
            @Override public long wallMillis() { return System.currentTimeMillis(); }
            @Override public long monotonicNanos() { return SystemClock.elapsedRealtimeNanos(); }
            @Override public int processId() { return android.os.Process.myPid(); }
        };
    }

    private static void installCrashHandler() {
        if (crashHandlerInstalled) return;
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (previous == null) return;
        try {
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                if (enabled) {
                    event(new DiagnosticEvent("process.recovery", "none", "process", 0, 0).severity("error")
                            .observed("reason", "java-uncaught").observed("javaClass", error.getClass().getName())
                            .message(error.getMessage()).pin("process-crash"));
                    add("process-crash", com.github.catvod.crawler.diagnostics.DiagnosticText.throwable(error), true);
                    DiagnosticLogBuffer current = buffer;
                    if (current != null) current.flushBestEffort(150);
                }
            } catch (Throwable ignored) {
                // The original crash handler always retains ownership of termination/reporting.
            } finally { previous.uncaughtException(thread, error); }
        });
        crashHandlerInstalled = true;
        } catch (RuntimeException ignored) { collectorFailure(); }
    }

    public static synchronized void setEnabled(boolean value) {
        categories = Prefers.getInt(PREF_CATEGORIES, DiagnosticCategories.ALL) & DiagnosticCategories.ALL;
        if (!value) com.github.catvod.crawler.diagnostics.DiagnosticCapture.stop("diagnostics-disabled");
        if (value) create().start(false);
        enabled = value;
        Prefers.put(PREF_ENABLED, value);
        verbose = value && Prefers.getBoolean(PREF_VERBOSE, false);
        if (value) beginCollection("enable");
        else if (buffer != null) buffer.disable();
    }

    static boolean resolveStartupEnabled(boolean hasStoredPreference, boolean storedEnabled) {
        return !hasStoredPreference || storedEnabled;
    }

    public static synchronized void restoreEnabled() {
        categories = Prefers.getInt(PREF_CATEGORIES, DiagnosticCategories.ALL) & DiagnosticCategories.ALL;
        boolean hasPref = Prefers.getPrefers().contains(PREF_ENABLED);
        enabled = resolveStartupEnabled(hasPref, Prefers.getBoolean(PREF_ENABLED, true));
        verbose = enabled && Prefers.getBoolean(PREF_VERBOSE, false);
        if (!enabled) return;
        create().start(true);
        beginCollection("restore");
    }

    public static boolean isCrashSession() { return crashSession; }

    public static boolean isCrashSessionTemporary() { return crashSessionTemporary; }

    /**
     * Serves crash evidence through the existing debug log page. When the user never enabled the
     * debug log, the session is memory-only and the preference is left untouched, so the crash
     * screen can auto-enable logs without changing the user's setting.
     *
     * @return true when this session had to enable logging temporarily
     */
    public static synchronized boolean beginCrashSession() {
        crashSession = true;
        categories = Prefers.getInt(PREF_CATEGORIES, DiagnosticCategories.ALL) & DiagnosticCategories.ALL;
        boolean hasPref = Prefers.getPrefers().contains(PREF_ENABLED);
        boolean temporary = !resolveStartupEnabled(hasPref, Prefers.getBoolean(PREF_ENABLED, true));
        crashSessionTemporary = temporary;
        if (!enabled) {
            if (buffer == null) {
                if (temporary) {
                    buffer = new DiagnosticLogBuffer(DiagnosticLogBuffer.Limits.standard(), new InMemoryDiagnosticFile(), clock());
                    installCrashHandler();
                } else {
                    create();
                }
            }
            buffer.start(!temporary);
            enabled = true;
        }
        return temporary;
    }

    /** Crash evidence bypasses category filters; it must be present whenever the session is served. */
    public static void appendCrashContext(String text) {
        DiagnosticLogBuffer current = buffer;
        if (enabled && current != null && text != null && !text.isEmpty()) current.add("crash", text, true);
    }

    /** One complete crash entry, uncapped and unescaped, for the crash-session debug page. */
    public static void appendCrashContextRaw(String text) {
        DiagnosticLogBuffer current = buffer;
        if (enabled && current != null && text != null && !text.isEmpty()) current.addRaw("crash", text, true);
    }

    private static void beginCollection(String reason) {
        logCategories(reason);
        event(new DiagnosticEvent("diag.session.begin", "none", "process", 0, 0)
                .observed("mode", "standard").observed("reason", reason)
                .unknown("captureStartedLate", DiagnosticEvent.Status.UNKNOWN)
                .coverage("session", DiagnosticEvent.Status.KNOWN)
                .coverage("health", DiagnosticEvent.Status.KNOWN)
                .coverage("decoder", DiagnosticEvent.Status.NOT_COLLECTED)
                .coverage("surface", DiagnosticEvent.Status.NOT_COLLECTED)
                .coverage("audioOutput", DiagnosticEvent.Status.NOT_COLLECTED)
                .pin("process-session"));
    }

    public static void add(String tag, String message) { add(tag, message, false); }

    static void add(String tag, String message, boolean critical) {
        DiagnosticLogBuffer current = buffer;
        if (!acceptsTag(tag) || current == null) return;
        current.add(tag, message, critical);
    }

    /** Capture entry for callers that already cleaned {@code message} for their own log sink. */
    static void addCleaned(String tag, DiagnosticText.Clean clean, String raw, boolean critical) {
        DiagnosticLogBuffer current = buffer;
        if (clean == null || !acceptsTag(tag) || current == null) return;
        current.addCleaned(tag, clean, raw, critical);
    }

    public static void event(DiagnosticEvent event) {
        DiagnosticLogBuffer current = buffer;
        if (enabled && current != null && DiagnosticCategories.accepts(categories, event.category())) current.event(event);
    }

    public static void collectorFailure() {
        DiagnosticLogBuffer current = buffer;
        if (enabled && current != null) current.collectorFailure();
    }

    /** Producer-published immutable cache; export never calls back into a player. */
    public static void collectorHealth(String id, DiagnosticEvent event, boolean partial, long generation) {
        DiagnosticLogBuffer current = buffer;
        if (enabled && current != null) current.collectorHealth(id, event, partial, generation);
    }

    public static String text() {
        if (!enabled) return "调试日志未开启";
        DiagnosticLogBuffer.Snapshot snapshot = incremental(-1, "", -1);
        if (snapshot == null) return "暂无调试日志";
        return DiagnosticLogBuffer.header(snapshot.health()) + snapshot.text();
    }

    public static List<String> snapshot() {
        DiagnosticLogBuffer.Snapshot snapshot = incremental(-1, "", -1);
        return snapshot == null ? List.of() : snapshot.lines();
    }

    public static List<String> observedOrigins() {
        DiagnosticLogBuffer current = buffer;
        return !enabled || current == null ? List.of() : current.origins();
    }

    public static DiagnosticLogBuffer.Snapshot incremental(long afterSeq, String runId, long generation) {
        DiagnosticLogBuffer current = buffer;
        return current == null ? null : current.snapshot(afterSeq, runId, generation);
    }

    public static DiagnosticLogBuffer.Export export() {
        DiagnosticLogBuffer current = buffer;
        if (enabled && current != null) return current.export(750);
        byte[] bytes = "调试日志未开启".getBytes(StandardCharsets.UTF_8);
        return new DiagnosticLogBuffer.Export(new ByteArrayInputStream(bytes), bytes.length, true, () -> new ByteArrayInputStream(bytes));
    }

    public static int size() {
        DiagnosticLogBuffer.Snapshot snapshot = incremental(-1, "", -1);
        return snapshot == null ? 0 : snapshot.lines().size();
    }

    public static long bytes() {
        DiagnosticLogBuffer current = buffer;
        return current == null ? 0 : current.health().get("diskBytes").getAsLong();
    }

    public static com.google.gson.JsonObject health() {
        DiagnosticLogBuffer current = buffer;
        return current == null ? null : current.health();
    }

    public static long version() { return buffer == null ? 0 : buffer.version(); }
    public static long captureGeneration() { return buffer == null ? 0 : buffer.generation(); }

    public static synchronized void clear() {
        com.github.catvod.crawler.diagnostics.DiagnosticCapture.stop("diagnostics-cleared");
        DiagnosticLogBuffer current = buffer;
        if (current == null) return;
        current.clear();
        if (enabled) beginCollection("clear");
    }
}
