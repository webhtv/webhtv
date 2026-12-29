package com.fongmi.hiker.compat;

import android.util.Log;

/**
 * 原 hiker 用 timber 打日志；这里统一走 mbed 通道。
 *
 * <p>默认只落 logcat；宿主（webhtv）启动时会挂上 {@link Sink}，
 * 于是引擎里的关键步骤也会进 app 自己的调试日志（设置-增强功能-调试日志），
 * 抓 bug 时不用再单独看 logcat。
 */
public final class HikerLog {

    public interface Sink {
        void log(String level, String message);
    }

    private static final String TAG = "Hiker";
    private static boolean enabled = true;
    private static volatile Sink sink;

    private HikerLog() {
    }

    public static void setEnabled(boolean value) { enabled = value; }

    public static void setSink(Sink value) { sink = value; }

    public static void d(String msg, Object... args) { emit("DEBUG", msg, args); }

    public static void i(String msg, Object... args) { emit("INFO", msg, args); }

    public static void w(String msg, Object... args) { emit("WARN", msg, args); }

    public static void e(String msg, Object... args) { emit("ERROR", msg, args); }

    public static void e(Throwable e, String msg, Object... args) {
        if (e == null) return;
        String text = format(msg, args) + " -> " + Log.getStackTraceString(e);
        Log.e(TAG, text);
        Sink current = sink;
        if (current != null) current.log("ERROR", text);
    }

    public static void e(Throwable e) {
        if (e == null) return;
        String trace = Log.getStackTraceString(e);
        Log.e(TAG, trace);
        Sink current = sink;
        if (current != null) current.log("ERROR", trace);
    }

    private static void emit(String level, String msg, Object... args) {
        String text = format(msg, args);
        switch (level) {
            case "DEBUG" -> { if (enabled) Log.d(TAG, text); }
            case "INFO" -> { if (enabled) Log.i(TAG, text); }
            case "WARN" -> { if (enabled) Log.w(TAG, text); }
            default -> Log.e(TAG, text);
        }
        Sink current = sink;
        if (current != null) current.log(level, text);
    }

    private static String format(String msg, Object... args) {
        if (msg == null) return "null";
        if (args == null || args.length == 0) return msg;
        try {
            return String.format(msg, args);
        } catch (Throwable e) {
            return msg;
        }
    }
}
