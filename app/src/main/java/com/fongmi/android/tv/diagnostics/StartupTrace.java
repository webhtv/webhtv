package com.fongmi.android.tv.diagnostics;

import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.diagnostics.DiagnosticCategories;

public final class StartupTrace {
    private static final long DISABLED = -1L;

    private StartupTrace() {
    }

    public static long begin() {
        if (!enabled()) return DISABLED;
        try {
            return SystemClock.elapsedRealtimeNanos();
        } catch (Throwable ignored) {
            return DISABLED;
        }
    }

    public static void end(String stage, long start, boolean ok) {
        if (start < 0 || !enabled()) return;
        switch (stage) {
            case "app.on_create", "home.on_create", "home.inflate", "home.init_view",
                 "background.total", "background.server", "background.proxy", "background.sync",
                 "background.remote", "background.lan_mesh", "background.nsd", "background.lab", "remote.reload_call",
                 "remote.reload_body" -> emit("span", stage, start, ok);
            default -> throw new IllegalArgumentException("Invalid startup span stage");
        }
    }

    public static void marker(String stage) {
        if (!enabled()) return;
        if (!"home.after_predraw".equals(stage)) throw new IllegalArgumentException("Invalid startup marker stage");
        emit("marker", stage, DISABLED, true);
    }

    private static boolean enabled() {
        return DebugLogStore.isEnabled() && DebugLogStore.categoryEnabled(DiagnosticCategories.Category.SYSTEM);
    }

    private static void emit(String kind, String stage, long start, boolean ok) {
        try {
            long end = SystemClock.elapsedRealtimeNanos();
            if (start == DISABLED) start = end;
            if (end < start || start < 0) return;
            SpiderDebug.log("startup", "startup-perf-v1 pid=" + Process.myPid()
                    + " kind=" + kind + " stage=" + stage + " start_ns=" + start + " end_ns=" + end
                    + " duration_us=" + (end - start) / 1000
                    + " thread=" + (Looper.myLooper() == Looper.getMainLooper() ? "main" : "background")
                    + " outcome=" + (ok ? "ok" : "error"));
        } catch (Throwable ignored) {
            // Best-effort diagnostics must not replace a startup failure from the measured code.
        }
    }
}
