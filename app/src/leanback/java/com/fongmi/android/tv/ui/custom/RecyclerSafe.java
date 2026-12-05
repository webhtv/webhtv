package com.fongmi.android.tv.ui.custom;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Safely runs RecyclerView adapter mutations and updates without triggering
 * IllegalStateException when Leanback or RecyclerView is mid-layout or scrolling.
 */
public final class RecyclerSafe {

    private static final int MAX_DEFER_FRAMES = 8;

    private RecyclerSafe() {
    }

    public static void run(@Nullable RecyclerView view, @NonNull Runnable action) {
        if (view == null) {
            action.run();
            return;
        }
        if (isHostFinished(view)) return;
        if (!view.isComputingLayout()) {
            action.run();
            return;
        }
        schedule(view, action, 0);
    }

    private static void schedule(@NonNull RecyclerView view, @NonNull Runnable action, int attempt) {
        Runnable task = () -> {
            if (isHostFinished(view)) return;
            if (!view.isAttachedToWindow() && attempt > 0) return;
            if (view.isComputingLayout()) {
                if (attempt < MAX_DEFER_FRAMES) schedule(view, action, attempt + 1);
                else view.post(() -> {
                    if (!isHostFinished(view) && !view.isComputingLayout()) action.run();
                });
                return;
            }
            action.run();
        };
        if (attempt == 0) {
            if (view.isAttachedToWindow()) view.post(task);
            else new Handler(Looper.getMainLooper()).post(task);
        } else {
            view.postOnAnimation(task);
        }
    }

    public static void updateChildFocusIds(@Nullable RecyclerView view, int targetViewId, int nextFocusUp, int nextFocusDown) {
        if (view == null) return;
        int upId = nextFocusUp == 0 ? View.NO_ID : nextFocusUp;
        int downId = nextFocusDown == 0 ? View.NO_ID : nextFocusDown;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child == null) continue;
            View target = targetViewId == View.NO_ID ? child : child.findViewById(targetViewId);
            if (target == null) target = child;
            if (nextFocusUp != -1) target.setNextFocusUpId(upId);
            if (nextFocusDown != -1) target.setNextFocusDownId(downId);
        }
    }

    private static boolean isHostFinished(@NonNull View view) {
        Context context = view.getContext();
        return context instanceof Activity activity && (activity.isFinishing() || activity.isDestroyed());
    }
}
