package com.fongmi.android.tv.ui.debug;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.dialog.DebugLogDialog;

import java.lang.ref.WeakReference;

/** Manages the in-app floating debug log bubble across all foreground activities. */
public final class DebugLogFloatingController {

    private static final DebugLogFloatingController INSTANCE = new DebugLogFloatingController();

    private boolean active;
    private boolean dialogExpanded;
    private boolean rightSide = true;
    private float yRatio = 0.72f;
    private WeakReference<FragmentActivity> currentActivity = new WeakReference<>(null);
    private WeakReference<DebugLogFloatingView> currentBubble = new WeakReference<>(null);

    private DebugLogFloatingController() {
    }

    public static DebugLogFloatingController get() {
        return INSTANCE;
    }

    public synchronized boolean isActive() {
        return active;
    }

    public synchronized void minimizeFromDialog(FragmentActivity activity) {
        active = true;
        dialogExpanded = false;
        if (activity != null) attachToActivity(activity);
    }

    public synchronized void disable() {
        active = false;
        dialogExpanded = false;
        detachCurrent();
    }

    public synchronized void onDialogShown() {
        dialogExpanded = true;
        detachCurrent();
    }

    public synchronized void onDialogDismissed(FragmentActivity activity) {
        dialogExpanded = false;
        if (active && activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            attachToActivity(activity);
        }
    }

    public synchronized void onActivityResumed(Activity activity) {
        if (!(activity instanceof FragmentActivity fragmentActivity)) return;
        currentActivity = new WeakReference<>(fragmentActivity);
        if (active && !dialogExpanded) {
            attachToActivity(fragmentActivity);
        }
    }

    public synchronized void onActivityPaused(Activity activity) {
        FragmentActivity current = currentActivity.get();
        if (current == activity) {
            detachCurrent();
        }
    }

    public synchronized void onActivityDestroyed(Activity activity) {
        FragmentActivity current = currentActivity.get();
        if (current == activity) {
            detachCurrent();
            currentActivity = new WeakReference<>(null);
        }
    }

    public synchronized void refreshRecordingBadge() {
        DebugLogFloatingView bubble = currentBubble.get();
        if (bubble != null) bubble.updateRecordingState(Setting.isDebugLog());
    }

    private void attachToActivity(FragmentActivity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        View contentView = activity.findViewById(android.R.id.content);
        if (!(contentView instanceof FrameLayout container)) return;
        detachCurrent();
        DebugLogFloatingView bubble = new DebugLogFloatingView(activity);
        bubble.updateRecordingState(Setting.isDebugLog());
        bubble.setAnchor(rightSide, yRatio);
        bubble.setListener(new DebugLogFloatingView.Listener() {
            @Override
            public void onExpand() {
                FragmentActivity host = currentActivity.get();
                if (host == null || host.isFinishing() || host.isDestroyed()) host = activity;
                if (host != null && !host.isFinishing() && !host.isDestroyed()) {
                    DebugLogDialog.show(host);
                }
            }

            @Override
            public void onDismissRequested() {
                disable();
            }

            @Override
            public void onPositionChanged(boolean snapRight, float ratio) {
                synchronized (DebugLogFloatingController.this) {
                    rightSide = snapRight;
                    yRatio = DebugLogFloatingView.clampRatio(ratio);
                }
            }
        });
        container.addView(bubble, bubble.defaultLayoutParams());
        bubble.bringToFront();
        currentActivity = new WeakReference<>(activity);
        currentBubble = new WeakReference<>(bubble);
    }

    private void detachCurrent() {
        DebugLogFloatingView bubble = currentBubble.get();
        currentBubble = new WeakReference<>(null);
        if (bubble == null) return;
        ViewGroup parent = (ViewGroup) bubble.getParent();
        if (parent != null) parent.removeView(bubble);
    }
}
