package com.fongmi.android.tv.ui.debug;

import java.util.Locale;

public final class DebugLogEntry {

    public enum Category {
        ERROR,
        DIAGNOSTIC,
        PLAYER,
        NETWORK,
        CONSOLE,
        API,
        SYSTEM,
        OTHER
    }

    public enum Severity {
        ERROR,
        WARN,
        OK,
        INFO
    }

    public final long id;
    public final String raw;
    public final String time;
    public final String shortTime;
    public final String thread;
    public final String tag;
    public final String message;
    public final Category category;
    public final Severity severity;
    public final String badge;
    public final String title;
    public final String detail;
    public final boolean serverRoutine;

    public DebugLogEntry(long id, String raw, String time, String shortTime, String thread, String tag, String message,
                         Category category, Severity severity, String badge, String title, String detail,
                         boolean serverRoutine) {
        this.id = id;
        this.raw = raw;
        this.time = time;
        this.shortTime = shortTime;
        this.thread = thread;
        this.tag = tag;
        this.message = message;
        this.category = category;
        this.severity = severity;
        this.badge = badge;
        this.title = title;
        this.detail = detail;
        this.serverRoutine = serverRoutine;
    }

    public boolean isError() {
        return severity == Severity.ERROR || category == Category.ERROR;
    }

    public int approxChars() {
        return (raw == null ? 0 : raw.length()) + (detail == null ? 0 : detail.length()) + 32;
    }

    public boolean matchesQuery(String lowerQuery) {
        if (lowerQuery == null || lowerQuery.isEmpty()) return true;
        return containsIgnoreCase(raw, lowerQuery)
                || containsIgnoreCase(badge, lowerQuery)
                || containsIgnoreCase(title, lowerQuery)
                || containsIgnoreCase(detail, lowerQuery);
    }

    private static boolean containsIgnoreCase(String text, String lowerQuery) {
        return text != null && !text.isEmpty() && text.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }
}
