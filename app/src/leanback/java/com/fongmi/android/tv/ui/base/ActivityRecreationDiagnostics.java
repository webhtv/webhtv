package com.fongmi.android.tv.ui.base;

import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Build;

import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.SpiderDebug;

import java.util.concurrent.atomic.AtomicLong;

final class ActivityRecreationDiagnostics {
    private static final String TAG = "activity-config";
    private static final AtomicLong NEXT_INSTANCE = new AtomicLong();
    private final long instance = NEXT_INSTANCE.incrementAndGet();
    private final String activity;
    private Configuration previous;
    private int explicitRequests;
    private String lastRequest = "none";

    ActivityRecreationDiagnostics(String activity) {
        this.activity = activity;
    }

    static boolean enabled() {
        return DebugLogStore.acceptsTag(TAG);
    }

    void created(Configuration configuration, boolean restored, int requestedOrientation) {
        if (!enabled()) return;
        previous = new Configuration(configuration);
        emit("create", "restored=" + restored + " requestedOrientation=" + requestedOrientation
                + " config={" + snapshot(configuration) + "}");
    }

    void recreateRequested(String reason, Configuration configuration, int requestedOrientation) {
        if (!enabled()) return;
        explicitRequests++;
        lastRequest = reason;
        emit("recreate-request", "reason=" + reason + " explicitRequests=" + explicitRequests
                + " requestedOrientation=" + requestedOrientation + " caller=" + caller()
                + " config={" + snapshot(configuration) + "}");
    }

    void configurationChanged(Configuration configuration) {
        if (!enabled()) return;
        Configuration after = new Configuration(configuration);
        emit("configuration-changed", "resourceDiff=" + diff(previous, after)
                + " before={" + snapshot(previous) + "} after={" + snapshot(after) + "}");
        previous = after;
    }

    void orientationRequested(int from, int to) {
        if (!enabled()) return;
        emit("orientation-request", "from=" + from + " to=" + to + " caller=" + caller());
    }

    void destroyed(Configuration configuration, int platformMask, boolean changing, boolean finishing) {
        if (!enabled()) return;
        emit("destroy", "changing=" + changing + " finishing=" + finishing
                + " platformMask=" + changes(platformMask) + " resourceDiff=" + diff(previous, configuration)
                + " explicitRequests=" + explicitRequests + " lastRequest=" + lastRequest
                + " before={" + snapshot(previous) + "} after={" + snapshot(configuration) + "}");
    }

    private void emit(String event, String details) {
        SpiderDebug.log(TAG, "event=" + event + " activity=" + activity + " instance=" + instance + " " + details);
    }

    private static String diff(Configuration before, Configuration after) {
        return before == null ? "unknown" : changes(new Configuration(before).diff(new Configuration(after)));
    }

    private static String snapshot(Configuration configuration) {
        if (configuration == null) return "unknown";
        String locales = configuration.getLocales().toLanguageTags();
        if (locales.length() > 120) locales = locales.substring(0, 120) + "...";
        return "orientation=" + configuration.orientation + " densityDpi=" + configuration.densityDpi
                + " fontScale=" + configuration.fontScale + " screenWidthDp=" + configuration.screenWidthDp
                + " screenHeightDp=" + configuration.screenHeightDp
                + " smallestScreenWidthDp=" + configuration.smallestScreenWidthDp
                + " screenLayout=0x" + Integer.toHexString(configuration.screenLayout)
                + " uiMode=0x" + Integer.toHexString(configuration.uiMode) + " locales=" + locales
                + " keyboard=" + configuration.keyboard + " keyboardHidden=" + configuration.keyboardHidden
                + " hardKeyboardHidden=" + configuration.hardKeyboardHidden
                + " navigation=" + configuration.navigation + " navigationHidden=" + configuration.navigationHidden
                + (Build.VERSION.SDK_INT >= 26 ? " colorMode=0x" + Integer.toHexString(configuration.colorMode) : "");
    }

    private static String changes(int mask) {
        int[] bits = {ActivityInfo.CONFIG_MCC, ActivityInfo.CONFIG_MNC, ActivityInfo.CONFIG_LOCALE,
                ActivityInfo.CONFIG_TOUCHSCREEN, ActivityInfo.CONFIG_KEYBOARD, ActivityInfo.CONFIG_KEYBOARD_HIDDEN,
                ActivityInfo.CONFIG_NAVIGATION, ActivityInfo.CONFIG_ORIENTATION, ActivityInfo.CONFIG_SCREEN_LAYOUT,
                ActivityInfo.CONFIG_UI_MODE, ActivityInfo.CONFIG_SCREEN_SIZE, ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE,
                ActivityInfo.CONFIG_DENSITY, ActivityInfo.CONFIG_LAYOUT_DIRECTION, ActivityInfo.CONFIG_COLOR_MODE,
                ActivityInfo.CONFIG_FONT_SCALE};
        String[] names = {"mcc", "mnc", "locale", "touchscreen", "keyboard", "keyboardHidden", "navigation",
                "orientation", "screenLayout", "uiMode", "screenSize", "smallestScreenSize", "density",
                "layoutDirection", "colorMode", "fontScale"};
        StringBuilder result = new StringBuilder("0x").append(Integer.toHexString(mask)).append('[');
        int remaining = mask;
        for (int i = 0; i < bits.length; i++) {
            if ((mask & bits[i]) == 0) continue;
            if (result.charAt(result.length() - 1) != '[') result.append('|');
            result.append(names[i]);
            remaining &= ~bits[i];
        }
        if (remaining != 0) result.append("|unknown=0x").append(Integer.toHexString(remaining));
        return result.append(']').toString();
    }

    private static String caller() {
        StackTraceElement[] stack = new Throwable().getStackTrace();
        StringBuilder result = new StringBuilder();
        int frames = 0;
        for (StackTraceElement frame : stack) {
            String name = frame.getClassName();
            if (!name.startsWith("com.fongmi.android.tv.")) continue;
            if (name.equals(ActivityRecreationDiagnostics.class.getName())) continue;
            if (name.equals(BaseActivity.class.getName())
                    && (frame.getMethodName().equals("recreate") || frame.getMethodName().equals("setRequestedOrientation"))) continue;
            if (frames++ > 0) result.append(" <- ");
            result.append(name).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
            if (frames == 6) break;
        }
        if (frames == 0) {
            for (StackTraceElement frame : stack) {
                if (frame.getClassName().equals(ActivityRecreationDiagnostics.class.getName())
                        || frame.getClassName().equals(BaseActivity.class.getName())) continue;
                if (frames++ > 0) result.append(" <- ");
                result.append(frame.getClassName()).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
                if (frames == 2) break;
            }
        }
        return result.length() == 0 ? "unknown" : result.toString();
    }
}
