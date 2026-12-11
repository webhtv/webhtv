package com.fongmi.android.tv.ui.dialog;

import android.app.Application;
import android.app.Dialog;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.server.LanClient;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.utils.Task;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;

import java.util.ArrayDeque;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class,
        instrumentedPackages = {"com.fongmi.android.tv"},
        shadows = {LanRemotePairDialogTest.Background.class, LanRemotePairDialogTest.MainThread.class,
                LanRemotePairDialogTest.Receiver.class, LanRemotePairDialogTest.Theme.class,
                LanRemotePairDialogTest.Dimensions.class})
public class LanRemotePairDialogTest {
    private ActivityController<TestActivity> controller;
    private AlertDialog dialog;
    private TextInputLayout input;
    private TextInputEditText code;
    private MaterialCheckBox confirm;
    private Button action;

    public static class TestActivity extends FragmentActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_Base);
            super.onCreate(state);
        }
    }

    @Before public void openDialog() {
        Background.tasks.clear();
        Receiver.fingerprint = "a".repeat(64);
        Receiver.pairCalls = 0;
        controller = Robolectric.buildActivity(TestActivity.class).setup();
        Device target = new Device();
        target.setUuid("receiver");
        target.setName("TV receiver");
        target.setIp("http://192.168.1.11:9978");
        LanRemotePairDialog.show(controller.get(), target, () -> {});
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        input = find(dialog.getWindow().getDecorView(), TextInputLayout.class);
        code = find(input, TextInputEditText.class);
        confirm = find(dialog.getWindow().getDecorView(), MaterialCheckBox.class);
        action = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
    }

    @After public void closeDialog() {
        if (dialog != null) dialog.dismiss();
        if (controller != null) controller.pause().stop().destroy();
        Background.tasks.clear();
    }

    @Test public void probingKeepsCodeVisibleButDisabled() {
        assertLocked();
        assertFalse(action.isEnabled());
    }

    @Test public void failedProbeKeepsCodeVisibleButDisabledAndAllowsRetry() {
        Receiver.fingerprint = null;
        Background.runNext();
        assertLocked();
        assertTrue(action.isEnabled());
        assertEquals(controller.get().getString(R.string.lan_pairing_retry), action.getText());
        action.performClick();
        assertLocked();
        assertFalse(action.isEnabled());
    }

    @Test public void successfulProbeRequiresConfirmationAndUncheckClearsCode() {
        Background.runNext();
        assertLocked();
        assertEquals(View.VISIBLE, confirm.getVisibility());
        assertFalse(action.isEnabled());
        confirm.setChecked(true);
        assertEquals(View.VISIBLE, input.getVisibility());
        assertTrue(input.isEnabled());
        assertTrue(code.isEnabled());
        assertTrue(action.isEnabled());
        code.setText("12345678");
        confirm.setChecked(false);
        assertLocked();
        assertEquals("", code.getText().toString());
        assertFalse(action.isEnabled());
    }

    @Test public void uncheckedSubmissionCannotQueuePairingEvenWithEightDigits() {
        Background.runNext();
        code.setText("12345678");
        action.performClick();
        assertEquals(0, Background.tasks.size());
        assertEquals(0, Receiver.pairCalls);
    }

    @Test public void checkedSubmissionStillRequiresEightDigitsAndLocksWhileSending() {
        Background.runNext();
        confirm.setChecked(true);
        code.setText("123");
        action.performClick();
        assertNotNull(input.getError());
        assertEquals(0, Background.tasks.size());
        code.setText("12345678");
        action.performClick();
        assertLocked();
        assertFalse(action.isEnabled());
        assertFalse(confirm.isEnabled());
        assertEquals(1, Background.tasks.size());
        Background.runNext();
        assertEquals(1, Receiver.pairCalls);
        assertTrue(input.isEnabled());
        assertTrue(code.isEnabled());
        assertTrue(action.isEnabled());
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-mdpi")
    public void renderVisibleLockedInputAfterProbeSuccessAndFailure() throws Exception {
        Background.runNext();
        assertLocked();
        capture("/tmp/lan-pair-input-after-unconfirmed.png");
        confirm.setChecked(true);
        assertTrue(input.isEnabled());
        assertTrue(code.isEnabled());
        capture("/tmp/lan-pair-input-after-confirmed.png");
        dialog.dismiss();
        Receiver.fingerprint = null;
        Device target = new Device();
        target.setUuid("receiver");
        target.setName("TV receiver");
        target.setIp("http://192.168.1.11:9978");
        LanRemotePairDialog.show(controller.get(), target, () -> {});
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        input = find(dialog.getWindow().getDecorView(), TextInputLayout.class);
        code = find(input, TextInputEditText.class);
        Background.runNext();
        assertLocked();
        capture("/tmp/lan-pair-input-after-probe-failed.png");
    }

    private void capture(String path) throws Exception {
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        View decor = dialog.getWindow().getDecorView();
        int width = 360;
        decor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST));
        decor.layout(0, 0, width, decor.getMeasuredHeight());
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                width, decor.getMeasuredHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
        canvas.drawColor(0xffffffff);
        decor.draw(canvas);
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(path)) {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
        }
    }

    private void assertLocked() {
        assertEquals("code entry must remain discoverable", View.VISIBLE, input.getVisibility());
        assertFalse("input layout must be disabled", input.isEnabled());
        assertFalse("edit control must be disabled", code.isEnabled());
    }

    private static <T extends View> T find(View view, Class<T> type) {
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = find(group.getChildAt(i), type);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Implements(value = com.fongmi.android.tv.utils.ResUtil.class, isInAndroidSdk = false)
    public static class Dimensions {
        @Implementation public static android.util.DisplayMetrics getDisplayMetrics() {
            return org.robolectric.RuntimeEnvironment.getApplication().getResources().getDisplayMetrics();
        }
    }

    @Implements(value = Task.class, isInAndroidSdk = false)
    public static class Background {
        static final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        @Implementation public static void execute(Runnable runnable) { tasks.add(runnable); }
        static void runNext() { tasks.remove().run(); }
    }

    @Implements(value = App.class, isInAndroidSdk = false)
    public static class MainThread {
        @Implementation public static void post(Runnable runnable) { runnable.run(); }
    }

    @Implements(value = LanClient.class, isInAndroidSdk = false)
    public static class Receiver {
        static String fingerprint;
        static int pairCalls;
        @Implementation public static String discoverFingerprint(String address) { return fingerprint; }
        @Implementation public static LanClient.PairResult pair(String address, String uuid, String pin, String code) {
            pairCalls++;
            return org.robolectric.util.ReflectionHelpers.callConstructor(LanClient.PairResult.class,
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class, false),
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(String.class, "Rejected test code"));
        }
    }

    @Implements(value = ThemeController.class, isInAndroidSdk = false)
    public static class Theme {
        @Implementation public static void bindDialog(Dialog dialog) {}
        @Implementation public static void bindWindowBackground(Drawable drawable) {}
    }
}
