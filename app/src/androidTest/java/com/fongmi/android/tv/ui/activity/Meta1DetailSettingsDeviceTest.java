package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.Setting;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class Meta1DetailSettingsDeviceTest {

    @Test
    public void genericControlsPersistWithoutChangingTmdbSourceAndLeaveTmdbPage() throws Exception {
        C16KeylessSourceDetailDeviceTest.requireMeta1Isolation();
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        boolean phone = context.getPackageName().endsWith(".meta1phone");
        Setting.putTmdbConfig("");
        Setting.putTmdbEnabled(false);
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ORIGINAL_ENHANCED);
        Setting.putDetailThemeMode(Setting.DETAIL_STYLE_NATIVE);
        Setting.putTmdbDetailBackdropSlide(false);
        Setting.putTmdbEpisodeFileSize(false);

        Intent root = new Intent().setClassName(context, "com.fongmi.android.tv.ui.activity."
                + (phone ? "HomeActivity" : "SettingActivity"));
        if (phone) root.putExtra("nav_position", 1);
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(root)) {
            assertNotNull("TMDB settings entry missing", awaitView("tmdb"));
            C16KeylessSourceDetailDeviceTest.captureMeta1("settings-root");
            click("detail");
            click("detailInteractionMode");
            choose(context.getString(R.string.setting_detail_open_enhanced));
            click("detailThemeMode");
            choose(context.getString(R.string.setting_detail_theme_cinema));
            click("detailBackdropSlide");
            click("detailEpisodeFileSize");
            assertEquals(Setting.DETAIL_OPEN_ENHANCED, Setting.getDetailOpenMode());
            assertEquals(Setting.DETAIL_STYLE_CINEMA, Setting.getDetailThemeMode());
            assertTrue(Setting.isTmdbDetailBackdropSlide());
            assertTrue(Setting.isTmdbEpisodeFileSize());
            assertFalse("generic Detail must not enable TMDB", Setting.isTmdbEnabled());
            C16KeylessSourceDetailDeviceTest.captureMeta1("settings-detail");

            pressBack(instrumentation);
            click("detail");
            assertLabel("detailInteractionModeText", context.getString(R.string.setting_detail_open_enhanced));
            assertLabel("detailThemeModeText", context.getString(R.string.setting_detail_theme_cinema));
            assertLabel("detailBackdropSlideText", context.getString(R.string.setting_on));
            assertLabel("detailEpisodeFileSizeText", context.getString(R.string.setting_on));
            pressBack(instrumentation);
            click("tmdb");
            awaitView("tmdbSource");
            assertNotNull(awaitView("tmdbMatchMode"));

            List<String> presentGenericIds = new ArrayList<>();
            boolean[] hasHistoryRow = {false};
            instrumentation.runOnMainSync(() -> {
                Activity activity = resumed();
                if (activity == null) return;
                hasHistoryRow[0] = findInActiveScreen(activity, "historyAggregation") != null;
                for (String id : new String[]{"detailInteractionMode", "detailThemeMode", "detailBackdropSlide", "detailEpisodeFileSize"}) {
                    if (findInActiveScreen(activity, id) != null) presentGenericIds.add(id);
                }
            });
            assertTrue("TMDB history row missing", hasHistoryRow[0]);
            assertTrue("generic rows still in TMDB page: " + presentGenericIds, presentGenericIds.isEmpty());
            C16KeylessSourceDetailDeviceTest.captureMeta1("settings-tmdb");
            instrumentation.runOnMainSync(() -> {
                Activity activity = resumed();
                if (activity != null) activity.finish();
            });
        }
    }

    private static void pressBack(android.app.Instrumentation instrumentation) {
        instrumentation.runOnMainSync(() -> {
            Activity activity = resumed();
            if (activity instanceof androidx.activity.ComponentActivity component) {
                component.getOnBackPressedDispatcher().onBackPressed();
            } else {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            }
        });
    }

    private static Activity resumed() {
        return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream()
                .findFirst().orElse(null);
    }

    private static View findInActiveScreen(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", R.class.getPackage().getName());
        if (id == 0) id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        if (id == 0) return null;
        if (activity instanceof FragmentActivity fa) {
            Fragment primary = fa.getSupportFragmentManager().getPrimaryNavigationFragment();
            if (primary != null && primary.getView() != null) {
                return primary.getView().findViewById(id);
            }
            for (Fragment fragment : fa.getSupportFragmentManager().getFragments()) {
                if (fragment != null && fragment.isVisible() && fragment.getView() != null) {
                    View found = fragment.getView().findViewById(id);
                    if (found != null) return found;
                }
            }
        }
        return activity.findViewById(id);
    }

    private static View awaitView(String name) {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        View[] result = new View[1];
        long deadline = SystemClock.uptimeMillis() + 8_000L;
        do {
            instrumentation.runOnMainSync(() -> {
                Activity activity = resumed();
                View row = activity == null ? null : findInActiveScreen(activity, name);
                result[0] = row != null && row.isShown() ? row : null;
            });
            if (result[0] != null) return result[0];
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("settings row not visible: " + name);
    }

    private static void click(String name) {
        View row = awaitView(name);
        boolean[] clicked = {false};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> clicked[0] = row.performClick());
        assertTrue("settings row not clickable: " + name, clicked[0]);
    }

    private static void assertLabel(String name, String expected) {
        TextView value = (TextView) awaitView(name);
        String[] actual = {null};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> actual[0] = value.getText().toString());
        assertEquals(expected, actual[0]);
    }

    private static void choose(String label) {
        var automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        long deadline = SystemClock.uptimeMillis() + 5_000L;
        do {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo item : root.findAccessibilityNodeInfosByText(label)) {
                    if (!label.contentEquals(item.getText() == null ? "" : item.getText())) continue;
                    for (AccessibilityNodeInfo node = item; node != null; node = node.getParent()) {
                        if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                    }
                }
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("dialog choice not clickable: " + label);
    }
}
