package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;

import com.google.android.material.floatingactionbutton.FloatingActionButton;

public class CustomFabBehavior extends FloatingActionButton.Behavior {

    /**
     * 浮层的半透明档。{@link FloatingActionButton#show()} 放的是 0→1 的 alpha 动画，
     * 播完就把 XML 里写的那个 alpha 顶掉了，滚动一次浮层就变实心 —— 所以显示完要把它还原。
     */
    public static final float FAB_ALPHA = 0.72f;

    public CustomFabBehavior() {
        super();
    }

    public CustomFabBehavior(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public boolean onStartNestedScroll(@NonNull CoordinatorLayout coordinatorLayout, @NonNull FloatingActionButton child, @NonNull View directTargetChild, @NonNull View target, int axes, int type) {
        return axes == ViewCompat.SCROLL_AXIS_VERTICAL || super.onStartNestedScroll(coordinatorLayout, child, directTargetChild, target, axes, type);
    }

    @Override
    public void onNestedScroll(@NonNull CoordinatorLayout coordinatorLayout, @NonNull FloatingActionButton child, @NonNull View target, int dxConsumed, int dyConsumed, int dxUnconsumed, int dyUnconsumed, int type, @NonNull int[] consumed) {
        super.onNestedScroll(coordinatorLayout, child, target, dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, type, consumed);
        if ("top".equals(child.getTag())) {
            if (dyConsumed > 0 && child.getVisibility() == View.INVISIBLE) {
                reveal(child);
            } else if (dyConsumed < 0 && child.getVisibility() == View.VISIBLE) {
                onHide(child);
            }
        } else {
            if (dyConsumed > 0 && child.getVisibility() == View.VISIBLE) {
                onHide(child);
            } else if (dyConsumed < 0 && child.getVisibility() == View.INVISIBLE) {
                reveal(child);
            }
        }
    }

    /** 显示浮层并还原半透明；原先各处直接调 {@code show()} 的地方一律走这里。 */
    public static void reveal(FloatingActionButton child) {
        child.show(new FloatingActionButton.OnVisibilityChangedListener() {
            @Override
            public void onShown(FloatingActionButton fab) {
                fab.setAlpha(FAB_ALPHA);
            }
        });
    }

    private void onHide(FloatingActionButton child) {
        child.hide(new FloatingActionButton.OnVisibilityChangedListener() {
            @Override
            public void onHidden(FloatingActionButton fab) {
                child.setVisibility(View.INVISIBLE);
                child.setAlpha(FAB_ALPHA);
            }
        });
    }
}