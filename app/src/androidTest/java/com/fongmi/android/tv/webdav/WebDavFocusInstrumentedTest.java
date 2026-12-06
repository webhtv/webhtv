package com.fongmi.android.tv.webdav;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.widget.CompoundButton;
import java.io.File;
import java.io.FileOutputStream;
import android.view.KeyEvent;
import android.view.View;

import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.ui.activity.HomeActivity;
import com.fongmi.android.tv.ui.dialog.WebDavSyncDialog;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.EnumSet;

import static org.junit.Assert.*;

/** Attached-window regression fixture; synthetic options are cached and never persisted or synced. */
public class WebDavFocusInstrumentedTest {
    @Test public void attachedTvFocusTraversesFieldsRowsAndFooterInBothDirections() throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        assertFalse("Do not run the focus fixture while WebDAV sync is active", WebDavSyncManager.get().isRunning());
        Field cached = WebDavSettings.class.getDeclaredField("cached");
        cached.setAccessible(true);
        WebDavSettings.Options previous = (WebDavSettings.Options) cached.get(null);
        WebDavSettings.Options synthetic = new WebDavSettings.Options(
                "https://example.invalid/webdav/", "fixture-user", "synthetic-password", "synthetic-passphrase",
                false, false, EnumSet.allOf(WebDavModule.class));
        Activity activity = null;
        WebDavSyncDialog dialog = null;
        try {
            instrumentation.runOnMainSync(() -> {
                try { cached.set(null, synthetic); }
                catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
            Intent intent = new Intent(instrumentation.getTargetContext(), HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            activity = instrumentation.startActivitySync(intent);
            assertTrue("TV build required", com.fongmi.android.tv.utils.Util.isLeanback());
            Activity host = activity;
            dialog = WebDavSyncDialog.create();
            WebDavSyncDialog shown = dialog;
            instrumentation.runOnMainSync(() -> shown.show(host));
            instrumentation.waitForIdleSync();

            int[] path = {com.fongmi.android.tv.R.id.endpoint, com.fongmi.android.tv.R.id.username,
                    com.fongmi.android.tv.R.id.password, com.fongmi.android.tv.R.id.passphrase,
                    com.fongmi.android.tv.R.id.anonymous, com.fongmi.android.tv.R.id.automatic,
                    com.fongmi.android.tv.R.id.selectAll, com.fongmi.android.tv.R.id.config,
                    com.fongmi.android.tv.R.id.history, com.fongmi.android.tv.R.id.keep,
                    com.fongmi.android.tv.R.id.tracks, com.fongmi.android.tv.R.id.devices,
                    com.fongmi.android.tv.R.id.search, com.fongmi.android.tv.R.id.web_home,
                    com.fongmi.android.tv.R.id.settings, com.fongmi.android.tv.R.id.spider,
                    com.fongmi.android.tv.R.id.login_state, com.fongmi.android.tv.R.id.remote_relay,
                    com.fongmi.android.tv.R.id.mpv_config, com.fongmi.android.tv.R.id.wallpaper,
                    com.fongmi.android.tv.R.id.save, com.fongmi.android.tv.R.id.sync,
                    com.fongmi.android.tv.R.id.close};
            View root = shown.getDialog().getWindow().getDecorView();
            instrumentation.runOnMainSync(() -> assertNotNull(root.findViewById(path[0])));
            View endpoint = root.findViewById(path[0]);
            instrumentation.runOnMainSync(() -> assertTrue("first editable control must take focus", endpoint.requestFocus()));
            assertFocus(root, path[0]);
            capture(root, "endpoint");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            instrumentation.waitForIdleSync();
            assertFocus(root, path[0]);
            boolean[] selectAllBefore = new boolean[1];
            instrumentation.runOnMainSync(() -> selectAllBefore[0] = ((CompoundButton) root.findViewById(com.fongmi.android.tv.R.id.selectAll)).isChecked());
            for (int i = 1; i < path.length; i++) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                instrumentation.waitForIdleSync();
                assertFocus(root, path[i]);
                assertVisible(root.findViewById(path[i]));
                if (root.findViewById(path[i]) instanceof CompoundButton) assertFocusedRowHighlight(root.findViewById(path[i]));
                if (path[i] == com.fongmi.android.tv.R.id.anonymous || path[i] == com.fongmi.android.tv.R.id.wallpaper
                        || path[i] == com.fongmi.android.tv.R.id.close) capture(root, name(root.findViewById(path[i])));
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            instrumentation.waitForIdleSync();
            assertFocus(root, path[path.length - 1]);
            for (int key : new int[]{KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT}) {
                instrumentation.sendKeyDownUpSync(key);
                assertFocus(root, path[path.length - 1]);
            }
            for (int i = path.length - 2; i >= 0; i--) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
                instrumentation.waitForIdleSync();
                assertFocus(root, path[i]);
                assertVisible(root.findViewById(path[i]));
            }
            instrumentation.runOnMainSync(() -> assertEquals(selectAllBefore[0],
                    ((CompoundButton) root.findViewById(com.fongmi.android.tv.R.id.selectAll)).isChecked()));
            for (int i = 0; i < 4; i++) {
                android.widget.EditText field = root.findViewById(path[i]);
                instrumentation.runOnMainSync(() -> field.setSelection(2));
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
                assertFocus(root, path[i]);
                assertEquals("Right edits the cursor without moving focus", 3, field.getSelectionStart());
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
                assertFocus(root, path[i]);
                assertEquals("Left edits the cursor without moving focus", 2, field.getSelectionStart());
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                assertFocus(root, path[i + 1]);
            }
            CompoundButton anonymous = root.findViewById(com.fongmi.android.tv.R.id.anonymous);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            assertFocus(root, anonymous.getId());
            assertTrue("Center toggles anonymous once", anonymous.isChecked());
            assertFalse(root.findViewById(path[1]).isEnabled());
            assertFalse(root.findViewById(path[2]).isEnabled());
            for (int expected : new int[]{path[3], path[0]}) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
                assertFocus(root, expected);
            }
            for (int expected : new int[]{path[3], anonymous.getId()}) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                assertFocus(root, expected);
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            assertFocus(root, anonymous.getId());
            assertFalse("A second Center restores anonymous without double-toggle", anonymous.isChecked());
            assertTrue(root.findViewById(path[1]).isEnabled());
            assertTrue(root.findViewById(path[2]).isEnabled());
        } catch (AssertionError failure) {
            if (dialog != null && dialog.getDialog() != null && dialog.getDialog().getWindow() != null) {
                try { capture(dialog.getDialog().getWindow().getDecorView(), "failure"); }
                catch (Exception captureFailure) { failure.addSuppressed(captureFailure); }
            }
            throw failure;
        } finally {
            if (dialog != null) {
                WebDavSyncDialog shown = dialog;
                instrumentation.runOnMainSync(shown::dismissAllowingStateLoss);
            }
            if (activity != null) {
                Activity launched = activity;
                instrumentation.runOnMainSync(launched::finish);
                instrumentation.waitForIdleSync();
            }
            instrumentation.runOnMainSync(() -> {
                try { cached.set(null, previous); }
                catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
        }
    }

    private static void assertFocus(View root, int expectedId) throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.waitForIdleSync();
        instrumentation.getUiAutomation().waitForIdle(150, 3000);
        View actual = root.findFocus();
        String expected = root.getResources().getResourceEntryName(expectedId);
        assertNotNull("no focused view; expected=" + expected, actual);
        assertEquals("expected=" + expected + "; actual=" + name(actual), expectedId, actual.getId());
        assertVisible(actual);
    }

    private static String name(View view) {
        if (view == null) return "none";
        if (view.getId() == View.NO_ID) return "no-id";
        try { return view.getResources().getResourceEntryName(view.getId()); }
        catch (android.content.res.Resources.NotFoundException ignored) { return "unknown-id"; }
    }

    private static void capture(View root, String stage) throws Exception {
        String prefix = InstrumentationRegistry.getArguments().getString("capturePrefix", "webdav-before");
        if (prefix.isEmpty()) return;
        assertTrue("capturePrefix must be a filename prefix", prefix.matches("[A-Za-z0-9_-]+"));
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Bitmap image = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull("screenshot unavailable", image);
        File file = new File(instrumentation.getTargetContext().getExternalFilesDir(null), prefix + "-" + stage + ".png");
        try (FileOutputStream stream = new FileOutputStream(file)) {
            assertTrue("screenshot encoding failed", image.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally {
            image.recycle();
        }
        Bundle status = new Bundle();
        status.putString("focus", name(root.findFocus()));
        status.putString("screenshot", file.getAbsolutePath());
        instrumentation.sendStatus(0, status);
    }

    private static void assertFocusedRowHighlight(View view) {
        android.graphics.drawable.Drawable background = view.getBackground();
        assertNotNull("focused checkbox needs a full-row highlight: " + name(view), background);
        assertTrue("focused checkbox needs a full-row state selector; actual=" + background.getClass().getName(),
                background instanceof android.graphics.drawable.StateListDrawable);
        assertTrue("focused checkbox background must be in its focused state: " + name(view),
                android.util.StateSet.stateSetMatches(new int[]{android.R.attr.state_focused}, background.getState()));
    }

    private static void assertVisible(View view) {
        Rect visible = new Rect();
        assertTrue("focused target must remain visible while scrolling: " + view.getResources().getResourceEntryName(view.getId()),
                view.getGlobalVisibleRect(visible) && !visible.isEmpty());
        assertEquals("focused control must be fully visible vertically: " + name(view), view.getHeight(), visible.height());
        assertEquals("focused control must be fully visible horizontally: " + name(view), view.getWidth(), visible.width());
    }
}
