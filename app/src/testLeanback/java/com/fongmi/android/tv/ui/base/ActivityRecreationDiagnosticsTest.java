package com.fongmi.android.tv.ui.base;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Bundle;
import android.widget.FrameLayout;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.event.RefreshEvent;
import com.github.catvod.Init;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.diagnostics.DiagnosticCategories;
import com.github.catvod.utils.Prefers;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.LooperMode;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
public class ActivityRecreationDiagnosticsTest {
    public static class Host extends BaseActivity {
        int platformMask;
        int recreateCalls;

        @Override public void recreate() {
            recreateCalls++;
            super.recreate();
        }

        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_App);
            super.onCreate(state);
        }

        @Override protected ViewBinding getBinding() {
            FrameLayout root = new FrameLayout(this);
            return () -> root;
        }

        @Override protected boolean customWall() { return false; }
        @Override public int getChangingConfigurations() { return platformMask; }
    }

    @Before public void setUp() {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
        Prefers.put("debug_log_categories", DiagnosticCategories.ALL);
        DebugLogStore.setEnabled(true);
        DebugLogStore.clear();
    }

    @After public void tearDown() {
        DebugLogStore.setEnabled(false);
    }

    @Test public void eachCreationHasAnInstanceIdentityAndOmitsIntentPayload() {
        String first;
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            first = event("create");
            assertTrue(first, first.contains("restored=false"));
            assertTrue(first, first.contains("densityDpi="));
            assertFalse(first, first.contains("vod_id="));
        }
        DebugLogStore.clear();
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            assertNotEquals(instance(first), instance(event("create")));
        }
    }

    @Test public void refreshRecreationRecordsEventAndSynchronousPublisher() {
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            DebugLogStore.clear();
            publishTheme();
            String line = event("recreate-request");
            assertTrue(line, line.contains("reason=refresh.THEME"));
            assertTrue(line, line.contains("publishTheme"));
            assertTrue(line, line.contains("caller="));
        }
    }

    private static void publishTheme() { RefreshEvent.theme(); }

    @Test public void refreshKeepsVirtualRecreateDispatchAndDoesNotLeakItsReason() {
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            host.get().recreateCalls = 0;
            publishTheme();
            assertTrue("refresh must still call subclass recreate", host.get().recreateCalls == 1);
            DebugLogStore.clear();
            host.get().recreate();
            assertTrue(event("recreate-request"), event("recreate-request").contains("reason=direct"));
        }
    }

    @Test public void lateEnableReportsMissingPreviousConfigurationAsUnknown() {
        DebugLogStore.setEnabled(false);
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            DebugLogStore.setEnabled(true);
            DebugLogStore.clear();
            host.get().onConfigurationChanged(new Configuration(host.get().getResources().getConfiguration()));
            String line = event("configuration-changed");
            assertTrue(line, line.contains("before={unknown}"));
            assertTrue(line, line.contains("resourceDiff=unknown"));
        }
    }

    @Test public void handledConfigurationReportsBeforeAndAfterWithoutMutatingInput() {
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            Configuration next = new Configuration(host.get().getResources().getConfiguration());
            next.densityDpi = 321;
            next.orientation = Configuration.ORIENTATION_LANDSCAPE;
            next.screenWidthDp = 961;
            next.screenHeightDp = 541;
            Configuration expected = new Configuration(next);
            DebugLogStore.clear();
            host.get().onConfigurationChanged(next);
            String line = event("configuration-changed");
            assertTrue(line, line.contains("before={"));
            assertTrue(line, line.contains("after={"));
            assertTrue(line, line.contains("densityDpi=321"));
            assertTrue(line, line.contains("screenWidthDp=961"));
            assertTrue(line, line.contains("density"));
            assertTrue(next.equals(expected));
        }
    }

    @Test public void destructionReportsPlatformMaskSeparatelyFromResourceDifference() {
        ActivityController<Host> host = Robolectric.buildActivity(Host.class).create();
        host.get().platformMask = ActivityInfo.CONFIG_KEYBOARD_HIDDEN | ActivityInfo.CONFIG_NAVIGATION;
        DebugLogStore.clear();
        host.destroy();
        String line = event("destroy");
        assertTrue(line, line.contains("platformMask=0x60"));
        assertTrue(line, line.contains("keyboardHidden"));
        assertTrue(line, line.contains("navigation"));
        assertTrue(line, line.contains("resourceDiff="));
        assertTrue(line, line.contains("explicitRequests=0"));
    }

    @Test public void disabledOrUnselectedDiagnosticsEmitNoActivityRecords() {
        DebugLogStore.setEnabled(false);
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            host.get().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }
        assertFalse(log().contains("activity-config"));
        DebugLogStore.setEnabled(true);
        DebugLogStore.setCategory(DiagnosticCategories.Category.SYSTEM, false);
        DebugLogStore.clear();
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            host.get().onConfigurationChanged(new Configuration(host.get().getResources().getConfiguration()));
        }
        assertFalse(log().contains("activity-config"));
    }

    @Test public void orientationRequestRecordsCallerAndTargetWithoutChangingSelection() {
        try (ActivityController<Host> host = Robolectric.buildActivity(Host.class).create()) {
            DebugLogStore.clear();
            host.get().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);
            String line = event("orientation-request");
            assertTrue(line, line.contains("to=12"));
            assertTrue(line, line.contains("orientationRequestRecordsCallerAndTarget"));
            assertTrue(host.get().getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);
        }
    }

    private static String log() { return String.join("\n", DebugLogStore.snapshot()); }

    private static String event(String name) {
        for (String line : DebugLogStore.snapshot()) {
            if (line.contains("activity-config:") && line.contains("event=" + name + " ")) return line;
        }
        throw new AssertionError("Missing activity-config event=" + name + "; log=" + log());
    }

    private static String instance(String line) {
        Matcher matcher = Pattern.compile("instance=([0-9]+)").matcher(line);
        assertTrue(line, matcher.find());
        return matcher.group(1);
    }
}
