package com.fongmi.android.tv.ui.dialog;

import android.view.View;
import android.widget.FrameLayout;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static android.view.View.MeasureSpec.EXACTLY;
import static android.view.View.MeasureSpec.makeMeasureSpec;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ControlDialogLayoutTest.TestApp.class, qualifiers = "w400dp-h850dp-port-mdpi")
public class ControlDialogLayoutTest {

    public static class TestApp extends App {
        @Override
        public void onCreate() {
        }
    }

    @Test
    public void expandedSettingsStayVisibleWhenWindowRotatesBeforeDisplayMetricsUpdate() {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            FragmentActivity activity = host.get();
            activity.setTheme(R.style.Theme_App);
            host.create();
            ControlDialog settings = ControlDialog.create();
            activity.getSupportFragmentManager().beginTransaction().add(settings, "settings").commitNow();
            BottomSheetDialog dialog = new BottomSheetDialog(activity);
            dialog.setContentView(settings.getBinding(activity.getLayoutInflater(), null).getRoot());
            settings.setBehavior(dialog);
            FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);

            assertExpandedAtBottom(sheet, 400, 850);
            assertExpandedAtBottom(sheet, 850, 400);
            assertExpandedAtBottom(sheet, 400, 850);
        }
    }

    private static void assertExpandedAtBottom(FrameLayout sheet, int width, int height) {
        View parent = (View) sheet.getParent();
        parent.measure(makeMeasureSpec(width, EXACTLY), makeMeasureSpec(height, EXACTLY));
        parent.layout(0, 0, width, height);
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, BottomSheetBehavior.from(sheet).getState());
        assertTrue("Settings must be visible inside the window", sheet.getHeight() > 0 && sheet.getTop() >= 0 && sheet.getTop() < height);
        assertEquals(height, sheet.getBottom());
    }
}
