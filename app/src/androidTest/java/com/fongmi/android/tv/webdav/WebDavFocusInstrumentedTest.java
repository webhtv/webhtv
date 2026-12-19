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
import android.view.MotionEvent;
import android.view.View;

import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.ui.dialog.WebDavSyncDialog;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.EnumSet;

import static org.junit.Assert.*;

/** Attached-window regression fixture; synthetic options are cached and never persisted or synced. */
public class WebDavFocusInstrumentedTest {
    @Test public void existingLocalSettingsAreReadableWithoutMutation() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("verifyStoredWebDavSettings")));
        byte[] stored = new WebDavCredentialStore().read();
        assertNotNull("No saved WebDAV settings to verify", stored);
        try {
            int version = new java.io.DataInputStream(new java.io.ByteArrayInputStream(stored)).readInt();
            Bundle status = new Bundle();
            status.putString("stream", "Local WebDAV settings decrypted; schema=" + version
                    + " encrypted=" + WebDavSettings.get().encrypted
                    + " automatic=" + WebDavSettings.get().automatic
                    + " endpointConfigured=" + !WebDavSettings.get().url.isEmpty() + "\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(0, status);
            Field cache = WebDavSettings.class.getDeclaredField("cached"); cache.setAccessible(true);
            Object previous = cache.get(null);
            try {
                cache.set(null, null);
                WebDavSettings.Options value = WebDavSettings.get();
                assertNotNull(value);
                WebDavSettings.Options plain = WebDavSettings.validate(new WebDavSettings.Options(value.url, value.username, value.password,
                        "", value.anonymous, false, false, value.modules,
                        value.pcSharing, value.pcHistory, value.pcSubscriptions, value.pcFavorites));
                assertFalse(plain.encrypted);
                assertEquals(value.pcSharing, plain.pcSharing);
                assertEquals(value.pcHistory, plain.pcHistory);
                assertEquals(value.pcSubscriptions, plain.pcSubscriptions);
                assertEquals(value.pcFavorites, plain.pcFavorites);
            } finally { cache.set(null, previous); }
        } finally { java.util.Arrays.fill(stored, (byte) 0); }
    }

    @Test public void rebuildPromptSurvivesRemoteScrimGestureAndKeepsExplicitDismissal() throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        assertFalse("Do not run the focus fixture while WebDAV sync is active", WebDavSyncManager.get().isRunning());
        Field cached = WebDavSettings.class.getDeclaredField("cached");
        cached.setAccessible(true);
        Object previous = cached.get(null);
        WebDavSettings.Options synthetic = new WebDavSettings.Options("https://example.invalid/", "", "", "",
                true, false, false, EnumSet.of(WebDavModule.KEEP));
        Activity activity = null;
        WebDavSyncDialog dialog = null;
        try {
            instrumentation.runOnMainSync(() -> {
                try { cached.set(null, synthetic); }
                catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
            Intent intent = new Intent(instrumentation.getTargetContext(), Class.forName("com.fongmi.android.tv.ui.activity.SettingEnhanceActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            activity = instrumentation.startActivitySync(intent);
            assertTrue("TV build required", com.fongmi.android.tv.utils.Util.isLeanback());
            Activity host = activity;
            instrumentation.runOnMainSync(() -> assertTrue(host.findViewById(com.fongmi.android.tv.R.id.webdavSync).requestFocus()));
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            instrumentation.waitForIdleSync();
            dialog = (WebDavSyncDialog) ((androidx.fragment.app.FragmentActivity) host)
                    .getSupportFragmentManager().findFragmentByTag("webdav_sync");
            assertNotNull(dialog);
            View parent = dialog.requireDialog().getWindow().getDecorView();
            androidx.appcompat.app.AlertDialog prompt = showRebuildPrompt(dialog);
            assertFocus(prompt.getWindow().getDecorView(), android.R.id.button2);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            assertFocus(prompt.getWindow().getDecorView(), android.R.id.button1);
            capture(prompt.getWindow().getDecorView(), "rebuild-before-scrim");
            sendScrimGesture(parent, instrumentation);
            instrumentation.waitForIdleSync();
            capture(prompt.getWindow().getDecorView(), "rebuild-after-scrim");
            assertTrue("Remote-associated outside gesture must not dismiss recovery confirmation", prompt.isShowing());
            assertFocus(prompt.getWindow().getDecorView(), android.R.id.button1);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
            sendScrimGesture(parent, instrumentation);
            assertFocus(prompt.getWindow().getDecorView(), android.R.id.button2);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            instrumentation.waitForIdleSync();
            assertFalse("Explicit Cancel must dismiss confirmation", prompt.isShowing());
            prompt = showRebuildPrompt(dialog);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            instrumentation.waitForIdleSync();
            assertFalse("Back must still dismiss confirmation", prompt.isShowing());
            assertTrue("Parent WebDAV sheet must remain open", dialog.requireDialog().isShowing());
            assertSame("Synthetic settings must not be replaced or persisted", synthetic, cached.get(null));
            assertFalse("Navigation must never start a sync", WebDavSyncManager.get().isRunning());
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

    private static androidx.appcompat.app.AlertDialog showRebuildPrompt(WebDavSyncDialog dialog) throws Exception {
        Field generation = WebDavSyncDialog.class.getDeclaredField("viewGeneration");
        Field confirmation = WebDavSyncDialog.class.getDeclaredField("rebuildConfirmation");
        java.lang.reflect.Method form = WebDavSyncDialog.class.getDeclaredMethod("formState");
        java.lang.reflect.Method show = WebDavSyncDialog.class.getDeclaredMethod("confirmRebuild", int.class, String[].class, WebDavSettings.Options.class);
        for (java.lang.reflect.AccessibleObject member : new java.lang.reflect.AccessibleObject[]{generation, confirmation, form, show}) member.setAccessible(true);
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            try { show.invoke(dialog, generation.getInt(dialog), form.invoke(dialog), WebDavSettings.get()); }
            catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
        instrumentation.waitForIdleSync();
        androidx.appcompat.app.AlertDialog prompt = (androidx.appcompat.app.AlertDialog) confirmation.get(dialog);
        assertNotNull("Synthetic recovery confirmation must be shown without running sync", prompt);
        assertTrue(prompt.isShowing());
        return prompt;
    }

    @Test public void attachedTvFocusTraversesFieldsRowsAndFooterInBothDirections() throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        assertFalse("Do not run the focus fixture while WebDAV sync is active", WebDavSyncManager.get().isRunning());
        Field cached = WebDavSettings.class.getDeclaredField("cached");
        cached.setAccessible(true);
        WebDavSettings.Options previous = (WebDavSettings.Options) cached.get(null);
        WebDavSettings.Options synthetic = new WebDavSettings.Options(
                "https://example.invalid/webdav/", "fixture-user", "synthetic-password", "synthetic-passphrase",
                false, false, false, EnumSet.allOf(WebDavModule.class));
        Activity activity = null;
        WebDavSyncDialog dialog = null;
        try {
            instrumentation.runOnMainSync(() -> {
                try { cached.set(null, synthetic); }
                catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
            Intent intent = new Intent(instrumentation.getTargetContext(), Class.forName("com.fongmi.android.tv.ui.activity.SettingEnhanceActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            activity = instrumentation.startActivitySync(intent);
            assertTrue("TV build required", com.fongmi.android.tv.utils.Util.isLeanback());
            Activity host = activity;
            instrumentation.runOnMainSync(() -> assertTrue(host.findViewById(com.fongmi.android.tv.R.id.webdavSync).requestFocus()));
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            instrumentation.waitForIdleSync();
            dialog = (WebDavSyncDialog) ((androidx.fragment.app.FragmentActivity) host)
                    .getSupportFragmentManager().findFragmentByTag("webdav_sync");
            assertNotNull("settings entry must open the WebDAV dialog", dialog);
            WebDavSyncDialog shown = dialog;

            int[] path = {com.fongmi.android.tv.R.id.endpoint, com.fongmi.android.tv.R.id.username,
                    com.fongmi.android.tv.R.id.password, com.fongmi.android.tv.R.id.encrypted,
                    com.fongmi.android.tv.R.id.anonymous, com.fongmi.android.tv.R.id.automatic,
                    com.fongmi.android.tv.R.id.pcSharing, com.fongmi.android.tv.R.id.selectAll,
                    com.fongmi.android.tv.R.id.config,
                    com.fongmi.android.tv.R.id.history, com.fongmi.android.tv.R.id.keep,
                    com.fongmi.android.tv.R.id.tracks, com.fongmi.android.tv.R.id.devices,
                    com.fongmi.android.tv.R.id.search, com.fongmi.android.tv.R.id.web_home,
                    com.fongmi.android.tv.R.id.settings, com.fongmi.android.tv.R.id.spider,
                    com.fongmi.android.tv.R.id.login_state, com.fongmi.android.tv.R.id.remote_relay,
                    com.fongmi.android.tv.R.id.mpv_config, com.fongmi.android.tv.R.id.wallpaper,
                    com.fongmi.android.tv.R.id.save, com.fongmi.android.tv.R.id.sync,
                    com.fongmi.android.tv.R.id.close};
            View root = shown.getDialog().getWindow().getDecorView();
            instrumentation.runOnMainSync(() -> {
                assertNotNull(root.findViewById(path[0]));
                assertFalse(((android.widget.CheckBox)root.findViewById(com.fongmi.android.tv.R.id.encrypted)).isChecked());
                assertEquals(View.GONE,root.findViewById(com.fongmi.android.tv.R.id.passphrase).getVisibility());
                assertFalse(root.findViewById(com.fongmi.android.tv.R.id.passphrase).isEnabled());
            });
            instrumentation.getUiAutomation().waitForIdle(150, 3000);
            View initialFocus = root.findFocus();
            capture(root, "entry");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            sendScrimGesture(root, instrumentation);
            instrumentation.waitForIdleSync();
            instrumentation.getUiAutomation().waitForIdle(150, 3000);
            assertTrue("Down followed by a touchscreen gesture on the scrim must not dismiss WebDAV",
                    shown.getDialog() != null && shown.getDialog().isShowing());
            capture(root, "first-down");
            assertNotNull("opening WebDAV must focus the address field", initialFocus);
            assertEquals("initial focus must be endpoint, not " + name(initialFocus), path[0], initialFocus.getId());
            assertFocus(root, path[1]);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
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
                if (path[i] == com.fongmi.android.tv.R.id.automatic) {
                    capture(root, "automatic-before-scrim");
                    sendScrimGesture(root, instrumentation);
                    instrumentation.waitForIdleSync();
                    instrumentation.getUiAutomation().waitForIdle(150, 3000);
                    capture(root, "automatic-after-scrim");
                    assertFocus(root, path[i]);
                }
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
            int encrypted = com.fongmi.android.tv.R.id.encrypted;
            for (int editable : new int[]{com.fongmi.android.tv.R.id.endpoint, com.fongmi.android.tv.R.id.username,
                    com.fongmi.android.tv.R.id.password}) {
                assertCursorArrows(root, instrumentation, editable);
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            }
            assertFocus(root, encrypted);
            CompoundButton anonymous = root.findViewById(com.fongmi.android.tv.R.id.anonymous);
            assertDirectionalFocus(root, instrumentation, KeyEvent.KEYCODE_DPAD_DOWN, anonymous.getId());
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            assertFocus(root, anonymous.getId());
            assertTrue("Center toggles anonymous once", anonymous.isChecked());
            assertFalse(root.findViewById(path[1]).isEnabled());
            assertFalse(root.findViewById(path[2]).isEnabled());
            for (int expected : new int[]{encrypted, path[0]}) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
                assertFocus(root, expected);
            }
            for (int expected : new int[]{encrypted, anonymous.getId()}) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                assertFocus(root, expected);
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            assertFocus(root, anonymous.getId());
            assertFalse("A second Center restores anonymous without double-toggle", anonymous.isChecked());
            assertTrue(root.findViewById(path[1]).isEnabled());
            assertTrue(root.findViewById(path[2]).isEnabled());
            assertPcSharingRemoteFocus(root, instrumentation);
            instrumentation.runOnMainSync(() -> assertEquals(selectAllBefore[0],
                    ((CompoundButton) root.findViewById(com.fongmi.android.tv.R.id.selectAll)).isChecked()));
            instrumentation.runOnMainSync(() -> assertTrue(root.findViewById(path[path.length - 1]).performClick()));
            instrumentation.waitForIdleSync();
            instrumentation.getUiAutomation().waitForIdle(150, 3000);
            assertFalse("Close button must still dismiss the dialog", shown.getDialog() != null && shown.getDialog().isShowing());
            instrumentation.runOnMainSync(() -> {
                try { cached.set(null, new WebDavSettings.Options(synthetic.url, synthetic.username, synthetic.password,
                        synthetic.passphrase, true, false, synthetic.modules)); }
                catch (IllegalAccessException error) { throw new AssertionError(error); }
                assertTrue(host.findViewById(com.fongmi.android.tv.R.id.webdavSync).requestFocus());
            });
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            instrumentation.waitForIdleSync();
            instrumentation.getUiAutomation().waitForIdle(150, 3000);
            dialog = (WebDavSyncDialog) ((androidx.fragment.app.FragmentActivity) host)
                    .getSupportFragmentManager().findFragmentByTag("webdav_sync");
            assertNotNull("immediate Down after reopening must not dismiss", dialog);
            assertTrue(dialog.getDialog().isShowing());
            View reopened = dialog.getDialog().getWindow().getDecorView();
            assertFalse("anonymous mode skips disabled username", reopened.findViewById(path[1]).isEnabled());
            assertFalse("anonymous mode skips disabled password", reopened.findViewById(path[2]).isEnabled());
            int focusAfterImmediateDown = reopened.findFocus() == null ? View.NO_ID : reopened.findFocus().getId();
            assertTrue("immediate Down must retain valid focus", focusAfterImmediateDown == path[0] || focusAfterImmediateDown == encrypted);
            if (focusAfterImmediateDown == path[0]) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                assertFocus(reopened, encrypted);
            }
            capture(reopened, "reopen-immediate-down");
            WebDavSyncDialog reopenedDialog = dialog;
            instrumentation.runOnMainSync(() -> {
                android.app.Dialog window = reopenedDialog.requireDialog();
                window.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
                window.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
            });
            instrumentation.waitForIdleSync();
            assertFalse("Back handled by the dialog must still dismiss it", dialog.getDialog() != null && dialog.getDialog().isShowing());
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

    private static void assertCursorArrows(View root, android.app.Instrumentation instrumentation, int id) throws Exception {
        assertFocus(root, id);
        android.widget.EditText field = root.findViewById(id);
        instrumentation.runOnMainSync(() -> field.setSelection(2));
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertFocus(root, id);
        assertEquals("Right edits the cursor without moving focus", 3, field.getSelectionStart());
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
        assertFocus(root, id);
        assertEquals("Left edits the cursor without moving focus", 2, field.getSelectionStart());
    }

    private static void assertPcSharingRemoteFocus(View root, android.app.Instrumentation instrumentation) throws Exception {
        int automatic = com.fongmi.android.tv.R.id.automatic, selectAll = com.fongmi.android.tv.R.id.selectAll;
        int encrypted = com.fongmi.android.tv.R.id.encrypted, passphrase = com.fongmi.android.tv.R.id.passphrase;
        int anonymous = com.fongmi.android.tv.R.id.anonymous;
        int pcHistory = com.fongmi.android.tv.R.id.pcHistory, pcSubscriptions = com.fongmi.android.tv.R.id.pcSubscriptions;
        int pcFavorites = com.fongmi.android.tv.R.id.pcFavorites;
        int[] pcCategories = {pcHistory, pcSubscriptions, pcFavorites};
        CompoundButton sharing = root.findViewById(com.fongmi.android.tv.R.id.pcSharing);
        CompoundButton encryption = root.findViewById(encrypted);
        assertFalse("PC sharing must start unchecked", sharing.isChecked());
        for (int id : pcCategories) assertFalse(name(root.findViewById(id)), root.findViewById(id).isEnabled());

        assertDirectionalFocus(root, instrumentation, KeyEvent.KEYCODE_DPAD_DOWN, automatic, sharing.getId());
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFocus(root, sharing.getId());
        assertTrue("Center enables PC sharing", sharing.isChecked());
        assertDirectionalFocus(root, instrumentation, KeyEvent.KEYCODE_DPAD_DOWN, pcHistory, pcSubscriptions, pcFavorites, selectAll);
        assertDirectionalFocus(root, instrumentation, KeyEvent.KEYCODE_DPAD_UP, pcFavorites, pcSubscriptions, pcHistory,
                sharing.getId(), automatic, anonymous, encrypted);

        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFocus(root, encrypted);
        assertTrue("Center enables Android encryption", encryption.isChecked());
        assertTrue("Encryption does not clear the PC draft selection", sharing.isChecked());
        assertFalse("Encryption disables PC sharing", sharing.isEnabled());
        for (int id : pcCategories) assertFalse(name(root.findViewById(id)), root.findViewById(id).isEnabled());
        assertDirectionalFocus(root, instrumentation, KeyEvent.KEYCODE_DPAD_DOWN, passphrase);
        assertCursorArrows(root, instrumentation, passphrase);
        assertDirectionalFocus(root, instrumentation, KeyEvent.KEYCODE_DPAD_DOWN, anonymous, automatic, selectAll);
        assertDirectionalFocus(root, instrumentation, KeyEvent.KEYCODE_DPAD_UP, automatic, anonymous, passphrase, encrypted);
    }

    private static void assertDirectionalFocus(View root, android.app.Instrumentation instrumentation, int key,
                                               int... targets) throws Exception {
        for (int target : targets) {
            instrumentation.sendKeyDownUpSync(key);
            assertFocus(root, target);
            if (root.findViewById(target) instanceof CompoundButton row) assertFocusedRowHighlight(row);
        }
    }

    private static void sendScrimGesture(View root, android.app.Instrumentation instrumentation) {
        Rect sheet = new Rect(), scrim = new Rect();
        instrumentation.runOnMainSync(() -> {
            View bottomSheet = root.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            assertTrue(bottomSheet.getLocalVisibleRect(sheet));
            View outside = root.findViewById(com.google.android.material.R.id.touch_outside);
            assertTrue(outside.getLocalVisibleRect(scrim));
            int[] location = new int[2];
            bottomSheet.getLocationOnScreen(location);
            sheet.offset(location[0], location[1]);
            outside.getLocationOnScreen(location);
            scrim.offset(location[0], location[1]);
        });
        int x = (scrim.left + sheet.left) / 2;
        int y = scrim.centerY();
        assertTrue("gesture must hit the outside scrim", scrim.contains(x, y) && !sheet.contains(x, y));
        long down = android.os.SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
                MotionEvent.ACTION_UP}) {
            int offset = action == MotionEvent.ACTION_DOWN ? 0 : 2;
            MotionEvent event = MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(),
                    action, x, y + offset, 0);
            try { instrumentation.sendPointerSync(event); }
            finally { event.recycle(); }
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
        status.putString("focusClass", root.findFocus() == null ? "none" : root.findFocus().getClass().getName());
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
