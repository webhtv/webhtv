package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.*;

import android.app.Application;
import android.os.Process;
import android.os.SystemClock;
import android.view.LayoutInflater;

import com.fongmi.android.tv.ui.activity.HomeActivity;
import com.github.catvod.Init;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.diagnostics.DiagnosticCategories;
import com.github.catvod.utils.Prefers;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowSystemClock;

import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class StartupTraceTest {
    private Class<?> trace;
    private static final Pattern LINE = Pattern.compile("startup-perf-v1 pid=(\\d+) kind=(span|marker) stage=([a-z._]+) start_ns=(\\d+) end_ns=(\\d+) duration_us=(\\d+) thread=(main|background) outcome=(ok|error)");

    @Before
    public void setUp() throws Exception {
        try {
            trace = Class.forName("com.fongmi.android.tv.diagnostics.StartupTrace");
        } catch (ClassNotFoundException missing) {
            fail("StartupTrace must implement the frozen startup-perf-v1 contract");
        }
        Init.set(RuntimeEnvironment.getApplication());
        // Initialize platform/native dependencies before any measured business interval.
        SystemClock.elapsedRealtimeNanos();
        Process.myPid();
        Prefers.put("debug_log_categories", DiagnosticCategories.ALL);
        DebugLogStore.setEnabled(true);
        DebugLogStore.clear();
    }

    @After
    public void tearDown() {
        if (trace != null) DebugLogStore.setEnabled(false);
    }

    @Test
    public void disabledAndUnselectedCategoryProduceNoRecordsOrStartToken() throws Exception {
        DebugLogStore.setEnabled(false);
        assertEquals(-1L, begin());
        end("home.on_create", 1, true);
        marker("home.after_predraw");
        assertEquals(0, lines().size());
        DebugLogStore.setEnabled(true);
        DebugLogStore.setCategory(DiagnosticCategories.Category.SYSTEM, false);
        assertEquals(-1L, begin());
        end("home.on_create", 1, true);
        marker("home.after_predraw");
        assertEquals(0, lines().size());
    }

    @Test
    public void spanUsesMonotonicClockAndFrozenFields() throws Exception {
        long start = begin();
        ShadowSystemClock.advanceBy(Duration.ofNanos(1_234_000));
        end("home.inflate", start, true);
        assertEquals(List.of("startup-perf-v1 pid=" + Process.myPid()
                + " kind=span stage=home.inflate start_ns=" + start + " end_ns=" + (start + 1_234_000)
                + " duration_us=1234 thread=main outcome=ok"), lines());
    }

    @Test
    public void markerHasOneTimestampAndZeroDuration() throws Exception {
        marker("home.after_predraw");
        Matcher line = parsed(lines().get(0));
        assertEquals("marker", line.group(2));
        assertEquals(line.group(4), line.group(5));
        assertEquals("0", line.group(6));
        assertEquals("ok", line.group(8));
    }

    @Test
    public void finallyRecordsFailureWithoutReplacingExceptionOrLeakingMessage() throws Exception {
        IllegalStateException original = new IllegalStateException("https://private.invalid/token?secret=abc /data/private");
        var home = new HomeActivity() {
            @Override
            public LayoutInflater getLayoutInflater() {
                throw original;
            }

            void inflate() {
                super.getBinding();
            }
        };
        assertSame(original, assertThrows(IllegalStateException.class, home::inflate));
        assertEquals(1, lines().size());
        Matcher line = parsed(lines().get(0));
        assertEquals("home.inflate", line.group(3));
        assertEquals("error", line.group(8));
        assertFalse(lines().get(0).contains("private"));

        DebugLogStore.setEnabled(false);
        assertSame(original, assertThrows(IllegalStateException.class, home::inflate));
        assertEquals(0, lines().size());
    }

    @Test
    public void rejectsUnknownOrWrongKindStageWithoutLoggingInput() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> end("https://private.invalid", begin(), true));
        assertThrows(IllegalArgumentException.class, () -> end("home.after_predraw", begin(), true));
        assertThrows(IllegalArgumentException.class, () -> marker("home.inflate"));
        assertEquals(0, lines().size());
    }

    @Test
    public void disabledStartAndMidSpanDisableDoNotEmitPartialRecords() throws Exception {
        DebugLogStore.setEnabled(false);
        long disabledStart = begin();
        DebugLogStore.setEnabled(true);
        end("home.on_create", disabledStart, true);
        long enabledStart = begin();
        DebugLogStore.setCategory(DiagnosticCategories.Category.SYSTEM, false);
        end("home.on_create", enabledStart, false);
        assertEquals(0, lines().size());
    }

    @Test
    public void entryTimestampCanPrecedeRestoringDebugGate() throws Exception {
        DebugLogStore.setEnabled(false);
        long entry = SystemClock.elapsedRealtimeNanos();
        ShadowSystemClock.advanceBy(Duration.ofMillis(2));
        DebugLogStore.setEnabled(true);
        end("app.on_create", entry, true);
        assertEquals("2000", parsed(lines().get(0)).group(6));
    }

    @Test
    public void allSpanStagesAreAcceptedAndConcurrentPairsRemainIndependent() throws Exception {
        String[] stages = {"app.on_create", "home.on_create", "home.inflate", "home.init_view",
                "background.total", "background.server", "background.proxy", "background.sync",
                "background.remote", "background.nsd", "background.lab", "remote.reload_call", "remote.reload_body"};
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();
        try {
            for (String stage : stages) results.add(pool.submit(() -> {
                ready.await();
                long start = begin();
                boolean success = false;
                try {
                    success = true;
                } finally {
                    end(stage, start, success);
                }
                return null;
            }));
            ready.countDown();
            for (Future<?> result : results) result.get();
        } finally {
            pool.shutdownNow();
        }
        assertEquals(stages.length, lines().size());
        for (String stage : stages) assertEquals(1L, lines().stream().filter(line -> line.contains("stage=" + stage + " ")).count());
        for (String text : lines()) {
            Matcher line = parsed(text);
            long start = Long.parseLong(line.group(4));
            long end = Long.parseLong(line.group(5));
            assertTrue(end >= start);
            assertEquals((end - start) / 1000, Long.parseLong(line.group(6)));
            assertEquals("background", line.group(7));
            assertEquals("ok", line.group(8));
        }
    }

    private long begin() throws Exception { return (long) invoke("begin", new Class<?>[0]); }
    private void end(String stage, long start, boolean success) throws Exception {
        invoke("end", new Class<?>[]{String.class, long.class, boolean.class}, stage, start, success);
    }
    private void marker(String stage) throws Exception { invoke("marker", new Class<?>[]{String.class}, stage); }
    private Object invoke(String name, Class<?>[] types, Object... args) throws Exception {
        try {
            return trace.getMethod(name, types).invoke(null, args);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception exception) throw exception;
            throw (Error) failure.getCause();
        }
    }
    private static List<String> lines() {
        List<String> result = new ArrayList<>();
        for (String line : DebugLogStore.snapshot()) {
            int start = line.indexOf("startup-perf-v1 ");
            if (start >= 0) result.add(line.substring(start).replaceFirst(" \\[logSeq=\\d+\\]$", ""));
        }
        return result;
    }
    private static Matcher parsed(String line) {
        Matcher matcher = LINE.matcher(line);
        assertTrue("invalid frozen record: " + line, matcher.matches());
        return matcher;
    }
}
