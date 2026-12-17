package com.fongmi.android.tv.ui.dialog;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.coordinatorlayout.widget.CoordinatorLayout;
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
import org.robolectric.shadows.ShadowLooper;

import java.time.Duration;

import static android.view.View.MeasureSpec.EXACTLY;
import static android.view.View.MeasureSpec.makeMeasureSpec;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlayerSheetLayoutTest.TestApp.class, qualifiers = "w400dp-h850dp-port-mdpi")
public class PlayerSheetLayoutTest {

    public static class TestApp extends App {
        @Override
        public void onCreate() {
        }
    }

    @Test
    public void legacyDisplayHeightOffsetCannotFitTheActualWindow() {
        withDialog((dialog, sheet, behavior) -> {
            CoordinatorLayout.LayoutParams params = (CoordinatorLayout.LayoutParams) sheet.getLayoutParams();
            params.height = 320;
            sheet.setLayoutParams(params);
            behavior.setFitToContents(false);
            behavior.setExpandedOffset(2340 - 320);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            layoutParent(sheet, 850, 400);
            assertEquals(320, sheet.getHeight());
            assertTrue("legacy display offset must reproduce overflow, not a fixture error", sheet.getBottom() > 400);
            System.out.println("legacy display=2340 parent=400 top=" + sheet.getTop() + " bottom=" + sheet.getBottom());
            assertThrows(AssertionError.class, () -> assertBottomBounds(sheet, 400, 0, 0, 320));
        });
    }

    @Test
    public void controlSheetStaysAtBottomAcrossPortraitLandscapeAndShrink() {
        withDialog((dialog, sheet, behavior) -> {
            PlayerSheetLayout.expandWithinParent(sheet, behavior, 320);
            layoutParent(sheet, 400, 850);
            assertBottomBounds(sheet, 850, 0, 0, 320);
            layoutParent(sheet, 850, 400);
            assertBottomBounds(sheet, 400, 0, 0, 320);
            layoutParent(sheet, 400, 220);
            assertBottomBounds(sheet, 220, 0, 0, 220);
            layoutParent(sheet, 400, 850);
            assertBottomBounds(sheet, 850, 0, 0, 320);
        });
    }

    @Test
    public void drawersKeepEveryMarginAndStartEndAlignmentAfterResizeAndReopen() {
        for (boolean atStart : new boolean[]{true, false}) {
            withDialog((dialog, sheet, behavior) -> {
                CoordinatorLayout.LayoutParams params = (CoordinatorLayout.LayoutParams) sheet.getLayoutParams();
                params.width = 300;
                params.gravity = (atStart ? Gravity.START : Gravity.END) | Gravity.BOTTOM;
                params.setMargins(atStart ? 16 : 12, 24, atStart ? 12 : 16, 32);
                sheet.setLayoutParams(params);
                PlayerSheetLayout.expandWithinParent(sheet, behavior, 700);
                layoutParent(sheet, 850, 400);
                assertBottomBounds(sheet, 400, 24, 32, 344);
                assertHorizontalBounds(sheet, atStart, 850);
                layoutParent(sheet, 400, 850);
                assertBottomBounds(sheet, 850, 24, 32, 700);
                assertHorizontalBounds(sheet, atStart, 400);
                layoutParent(sheet, 850, 220);
                assertBottomBounds(sheet, 220, 24, 32, 164);
                assertHorizontalBounds(sheet, atStart, 850);
                dialog.dismiss();
                dialog.show();
                PlayerSheetLayout.expandWithinParent(sheet, behavior, 280);
                layoutParent(sheet, 850, 400);
                assertBottomBounds(sheet, 400, 24, 32, 280);
                assertHorizontalBounds(sheet, atStart, 850);
            });
        }
    }

    @Test
    public void drawerAlsoHonorsParentPaddingInsideTheActualWindow() {
        withDialog((dialog, sheet, behavior) -> {
            ((View) sheet.getParent()).setPadding(10, 12, 14, 18);
            CoordinatorLayout.LayoutParams params = (CoordinatorLayout.LayoutParams) sheet.getLayoutParams();
            params.width = 300;
            params.gravity = Gravity.END | Gravity.BOTTOM;
            params.setMargins(12, 24, 16, 32);
            sheet.setLayoutParams(params);
            PlayerSheetLayout.expandWithinParent(sheet, behavior, 700);
            layoutParent(sheet, 850, 400);
            assertBottomBounds(sheet, 400, 36, 50, 314);
            assertEquals(820, sheet.getRight());
        });
    }

    @Test
    public void drawerWidthCapShrinksWithTheActualWindowAndRestores() {
        withDialog((dialog, sheet, behavior) -> {
            CoordinatorLayout.LayoutParams params = (CoordinatorLayout.LayoutParams) sheet.getLayoutParams();
            params.width = 300;
            params.gravity = Gravity.END | Gravity.BOTTOM;
            params.setMargins(12, 24, 16, 32);
            sheet.setLayoutParams(params);
            PlayerSheetLayout.expandWithinParent(sheet, behavior, 160);
            layoutParent(sheet, 220, 400);
            assertBottomBounds(sheet, 400, 24, 32, 160);
            assertEquals(192, sheet.getWidth());
            assertEquals(12, sheet.getLeft());
            assertEquals(204, sheet.getRight());
            layoutParent(sheet, 850, 400);
            assertBottomBounds(sheet, 400, 24, 32, 160);
            assertHorizontalBounds(sheet, false, 850);
        });
    }

    private static void withDialog(Scenario scenario) {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            FragmentActivity activity = host.get();
            activity.setTheme(R.style.Theme_App);
            host.setup();
            BottomSheetDialog dialog = new BottomSheetDialog(activity);
            dialog.setContentView(new FrameLayout(activity));
            dialog.show();
            FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            try {
                scenario.run(dialog, sheet, BottomSheetBehavior.from(sheet));
            } finally {
                dialog.dismiss();
            }
        }
    }

    private static void layoutParent(FrameLayout sheet, int width, int height) {
        View parent = (View) sheet.getParent();
        parent.forceLayout();
        sheet.forceLayout();
        parent.measure(makeMeasureSpec(width, EXACTLY), makeMeasureSpec(height, EXACTLY));
        parent.layout(0, 0, width, height);
        ShadowLooper.shadowMainLooper().idleFor(Duration.ofSeconds(1));
        parent.forceLayout();
        sheet.forceLayout();
        parent.measure(makeMeasureSpec(width, EXACTLY), makeMeasureSpec(height, EXACTLY));
        parent.layout(0, 0, width, height);
    }

    private static void assertBottomBounds(FrameLayout sheet, int parentHeight, int topMargin, int bottomMargin, int height) {
        assertEquals("sheet height is bounded by the actual window and preferred cap", height, sheet.getHeight());
        assertTrue("sheet must clear the top safety margin: top=" + sheet.getTop(), sheet.getTop() >= topMargin);
        assertEquals("expanded sheet must align with the actual window bottom margin", parentHeight - bottomMargin, sheet.getBottom());
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, BottomSheetBehavior.from(sheet).getState());
    }

    private static void assertHorizontalBounds(FrameLayout sheet, boolean atStart, int parentWidth) {
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) sheet.getLayoutParams();
        assertEquals(atStart ? 16 : 12, params.leftMargin);
        assertEquals(atStart ? 12 : 16, params.rightMargin);
        assertEquals(24, params.topMargin);
        assertEquals(32, params.bottomMargin);
        assertEquals(300, sheet.getWidth());
        if (atStart) assertEquals(16, sheet.getLeft());
        else assertEquals(parentWidth - 16, sheet.getRight());
    }

    private interface Scenario {
        void run(BottomSheetDialog dialog, FrameLayout sheet, BottomSheetBehavior<FrameLayout> behavior);
    }
}
