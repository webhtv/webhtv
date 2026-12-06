package com.fongmi.android.tv.ui.custom;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Safely runs RecyclerView adapter mutations and updates without triggering
 * IllegalStateException when Leanback or RecyclerView is mid-layout or scrolling,
 * while strictly preserving per-RecyclerView FIFO ordering across deferred and
 * synchronous calls.
 */
public final class RecyclerSafe {

    private static final int MAX_DEFER_FRAMES = 16;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Map<RecyclerView, QueueState> PENDING = new WeakHashMap<>();

    private static final class QueueState {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        boolean scheduled;
        boolean executingCurrent;
    }

    private RecyclerSafe() {
    }

    public static void run(@Nullable RecyclerView view, @NonNull Runnable action) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN_HANDLER.post(() -> run(view, action));
            return;
        }
        if (view == null) {
            action.run();
            return;
        }
        if (isHostFinished(view)) {
            clearQueue(view);
            return;
        }
        QueueState state = PENDING.get(view);
        if (!view.isComputingLayout() && (state == null || state.tasks.isEmpty() || state.executingCurrent)) {
            action.run();
            return;
        }
        enqueue(view, action);
    }

    public static void runAll(@NonNull Runnable action, @Nullable RecyclerView... views) {
        runAllInternal(action, 0, views);
    }

    private static void runAllInternal(@NonNull Runnable action, int attempt, @Nullable RecyclerView... views) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN_HANDLER.post(() -> runAllInternal(action, attempt, views));
            return;
        }
        if (views == null || views.length == 0) {
            action.run();
            return;
        }
        RecyclerView computing = null;
        RecyclerView queued = null;
        for (RecyclerView view : views) {
            if (view == null) continue;
            if (isHostFinished(view)) {
                clearQueue(view);
                return;
            }
            if (computing == null && view.isComputingLayout()) {
                computing = view;
            } else if (queued == null && hasBlockedQueue(view)) {
                queued = view;
            }
        }
        if (computing == null && queued == null) {
            action.run();
            return;
        }
        if (computing == null) {
            enqueue(queued, () -> runAllInternal(action, attempt, views));
            return;
        }
        if (attempt >= MAX_DEFER_FRAMES) {
            MAIN_HANDLER.postDelayed(() -> {
                for (RecyclerView view : views) {
                    if (view == null) continue;
                    if (isHostFinished(view) || view.isComputingLayout()) return;
                }
                action.run();
            }, 16);
            return;
        }
        final RecyclerView target = computing;
        final int nextAttempt = attempt + 1;
        postNextFrame(target, () -> runAllInternal(action, nextAttempt, views), attempt > 0);
    }

    private static boolean hasBlockedQueue(@NonNull RecyclerView view) {
        QueueState state = PENDING.get(view);
        return state != null && !state.tasks.isEmpty() && !state.executingCurrent;
    }

    private static void enqueue(@NonNull RecyclerView view, @NonNull Runnable action) {
        QueueState state = PENDING.get(view);
        if (state == null) {
            state = new QueueState();
            PENDING.put(view, state);
        }
        state.tasks.addLast(action);
        if (!state.scheduled) {
            state.scheduled = true;
            scheduleDrain(view, state, 0);
        }
    }

    private static void scheduleDrain(@NonNull RecyclerView view, @NonNull QueueState state, int attempt) {
        Runnable task = () -> {
            if (isHostFinished(view)) {
                clearQueue(view);
                return;
            }
            if (state.tasks.isEmpty()) {
                state.scheduled = false;
                if (PENDING.get(view) == state) PENDING.remove(view);
                return;
            }
            if (view.isComputingLayout()) {
                if (attempt < MAX_DEFER_FRAMES) {
                    scheduleDrain(view, state, attempt + 1);
                } else {
                    MAIN_HANDLER.postDelayed(() -> {
                        if (!isHostFinished(view) && !view.isComputingLayout()) {
                            drainNow(view, state);
                        } else {
                            clearQueue(view);
                        }
                    }, 16);
                }
                return;
            }
            drainNow(view, state);
        };
        postNextFrame(view, task, attempt > 0);
    }

    private static void drainNow(@NonNull RecyclerView view, @NonNull QueueState state) {
        while (!state.tasks.isEmpty()) {
            if (isHostFinished(view)) {
                clearQueue(view);
                return;
            }
            if (view.isComputingLayout()) {
                scheduleDrain(view, state, 0);
                return;
            }
            Runnable next = state.tasks.pollFirst();
            if (next == null) continue;
            state.executingCurrent = true;
            try {
                next.run();
            } finally {
                state.executingCurrent = false;
            }
        }
        state.scheduled = false;
        if (PENDING.get(view) == state) PENDING.remove(view);
    }

    private static void clearQueue(@NonNull RecyclerView view) {
        QueueState state = PENDING.remove(view);
        if (state != null) {
            state.tasks.clear();
            state.scheduled = false;
            state.executingCurrent = false;
        }
    }

    private static void postNextFrame(@NonNull RecyclerView view, @NonNull Runnable task, boolean nextAnimationFrame) {
        if (view.isAttachedToWindow()) {
            if (nextAnimationFrame) view.postOnAnimation(task);
            else view.post(task);
        } else {
            if (nextAnimationFrame) MAIN_HANDLER.postDelayed(task, 16);
            else MAIN_HANDLER.post(task);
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
        while (context instanceof ContextWrapper wrapper && !(context instanceof Activity)) {
            context = wrapper.getBaseContext();
        }
        return context instanceof Activity activity && (activity.isFinishing() || activity.isDestroyed());
    }
}
