package com.fongmi.android.tv.ui.dialog;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.coordinatorlayout.widget.CoordinatorLayout;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import java.util.WeakHashMap;

/** Expands player sheets within the CoordinatorLayout's measured bounds and safety margins. */
public final class PlayerSheetLayout {

    private static final WeakHashMap<BottomSheetBehavior<?>, Placement> PLACEMENTS = new WeakHashMap<>();

    private PlayerSheetLayout() {
    }

    public static <V extends View> void expandWithinParent(@NonNull V sheet,
                                                         @NonNull BottomSheetBehavior<V> behavior,
                                                         int preferredHeight) {
        CoordinatorLayout.LayoutParams params = (CoordinatorLayout.LayoutParams) sheet.getLayoutParams();
        Placement placement = PLACEMENTS.get(behavior);
        if (placement == null) {
            placement = new Placement();
            PLACEMENTS.put(behavior, placement);
            sheet.addOnLayoutChangeListener(placement);
        }
        placement.setMargins(params);
        int horizontal = params.gravity & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK;
        params.gravity = (horizontal == 0 ? Gravity.CENTER_HORIZONTAL : horizontal) | Gravity.BOTTOM;
        if (params.width > 0) {
            behavior.setMaxWidth(params.width);
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        }
        params.height = ViewGroup.LayoutParams.MATCH_PARENT;
        sheet.setLayoutParams(params);
        behavior.setFitToContents(false);
        behavior.setExpandedOffset(0);
        behavior.setMaxHeight(Math.max(1, preferredHeight));
        behavior.setPeekHeight(Math.max(1, preferredHeight));
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    private static final class Placement implements View.OnLayoutChangeListener {
        private int left;
        private int top;
        private int right;
        private int bottom;

        private void setMargins(ViewGroup.MarginLayoutParams params) {
            left = params.leftMargin;
            top = params.topMargin;
            right = params.rightMargin;
            bottom = params.bottomMargin;
        }

        @Override
        public void onLayoutChange(View sheet, int left, int top, int right, int bottom,
                                   int oldLeft, int oldTop, int oldRight, int oldBottom) {
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) sheet.getLayoutParams();
            // Material's inset listener replaces these margins; retain the player's explicit safety gutters.
            if (params.leftMargin != this.left || params.topMargin != this.top || params.rightMargin != this.right || params.bottomMargin != this.bottom) {
                params.setMargins(this.left, this.top, this.right, this.bottom);
                sheet.requestLayout();
            }
            sheet.post(() -> {
                if (!(sheet.getParent() instanceof ViewGroup parent)) return;
                int targetBottom = parent.getHeight() - parent.getPaddingBottom() - this.bottom;
                sheet.offsetTopAndBottom(targetBottom - sheet.getBottom());
            });
        }
    }
}
