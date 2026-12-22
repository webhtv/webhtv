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
import java.util.ArrayList;
import java.util.List;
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
    private static final long BACKOFF_DELAY_MS = 64L;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Map<RecyclerView, QueueState> PENDING = new WeakHashMap<>();

    private static final class QueueState {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        boolean scheduled;
        boolean executingCurrent;
        int deferFrames;
        Runnable scheduledCallback;
    }

    private static final class BarrierTask implements Runnable {
        final Runnable action;
        final RecyclerView[] views;
        int retryFrames;
        boolean cancelled;

        BarrierTask(@NonNull Runnable action, @NonNull RecyclerView[] views) {
            this.action = action;
            this.views = views;
        }

        @Override
        public void run() {
            action.run();
        }

        boolean includes(@NonNull RecyclerView view) {
            for (RecyclerView item : views) if (item == view) return true;
            return false;
        }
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
            cancelBarriersFor(view);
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
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN_HANDLER.post(() -> runAll(action, views));
            return;
        }
        runAllInternal(action, uniqueViews(views));
    }

    private static void runAllInternal(@NonNull Runnable action, @NonNull RecyclerView[] views) {
        if (views.length == 0) {
            action.run();
            return;
        }
        for (RecyclerView view : views) {
            if (!isHostFinished(view)) continue;
            cancelBarriersFor(view);
            clearQueue(view);
            return;
        }
        boolean allIdle = true;
        boolean allSafe = true;
        for (RecyclerView view : views) {
            if (view.isComputingLayout()) allIdle = false;
            QueueState state = PENDING.get(view);
            if (state != null && !state.tasks.isEmpty() && !state.executingCurrent) allSafe = false;
        }
        if (allIdle && allSafe) {
            executeAtomic(action, views);
            return;
        }
        BarrierTask barrier = new BarrierTask(action, views);
        for (RecyclerView view : views) {
            QueueState state = getOrCreate(view);
            state.tasks.addLast(barrier);
        }
        for (RecyclerView view : views) scheduleDrain(view, PENDING.get(view), 0);
    }

    private static RecyclerView[] uniqueViews(@Nullable RecyclerView[] views) {
        if (views == null || views.length == 0) return new RecyclerView[0];
        List<RecyclerView> unique = new ArrayList<>(views.length);
        for (RecyclerView view : views) if (view != null && !unique.contains(view)) unique.add(view);
        return unique.toArray(new RecyclerView[0]);
    }

    private static void executeAtomic(@NonNull Runnable action, @NonNull RecyclerView[] views) {
        QueueState[] states = new QueueState[views.length];
        boolean[] previous = new boolean[views.length];
        for (int i = 0; i < views.length; i++) {
            states[i] = getOrCreate(views[i]);
            previous[i] = states[i].executingCurrent;
            states[i].executingCurrent = true;
        }
        try {
            action.run();
        } finally {
            for (int i = 0; i < states.length; i++) {
                states[i].executingCurrent = previous[i];
                cleanupIfIdle(views[i], states[i]);
            }
        }
    }

    private static QueueState getOrCreate(@NonNull RecyclerView view) {
        QueueState state = PENDING.get(view);
        if (state == null) {
            state = new QueueState();
            PENDING.put(view, state);
        }
        return state;
    }

    private static void enqueue(@NonNull RecyclerView view, @NonNull Runnable action) {
        QueueState state = getOrCreate(view);
        state.tasks.addLast(action);
        scheduleDrain(view, state, state.deferFrames);
    }

    private static void scheduleDrain(@NonNull RecyclerView view, @Nullable QueueState state, int retryFrames) {
        if (state == null || PENDING.get(view) != state) return;
        if (isHostFinished(view)) {
            clearQueue(view);
            return;
        }
        if (state.tasks.isEmpty()) {
            cleanupIfIdle(view, state);
            return;
        }
        if (state.scheduled) return;
        long delay = retryFrames >= MAX_DEFER_FRAMES ? BACKOFF_DELAY_MS : 0L;
        boolean nextAnimationFrame = retryFrames > 0 && delay == 0L;
        Runnable callback = new Runnable() {
            @Override
            public void run() {
                if (PENDING.get(view) != state || state.scheduledCallback != this) return;
                state.scheduledCallback = null;
                state.scheduled = false;
                if (isHostFinished(view)) {
                    clearQueue(view);
                    return;
                }
                if (state.tasks.isEmpty()) {
                    cleanupIfIdle(view, state);
                    return;
                }
                if (view.isComputingLayout()) {
                    Runnable first = state.tasks.peekFirst();
                    if (first instanceof BarrierTask barrier) {
                        bumpBarrierRetry(barrier);
                        scheduleBarrierRetries(barrier);
                    } else {
                        state.deferFrames = Math.min(MAX_DEFER_FRAMES, state.deferFrames + 1);
                        scheduleDrain(view, state, state.deferFrames);
                    }
                    return;
                }
                state.deferFrames = 0;
                drainNow(view, state);
            }
        };
        state.scheduled = true;
        state.scheduledCallback = callback;
        if (delay > 0) postDelayed(view, callback, delay);
        else postNextFrame(view, callback, nextAnimationFrame);
    }

    private static void drainNow(@NonNull RecyclerView view, @NonNull QueueState state) {
        while (!state.tasks.isEmpty()) {
            if (PENDING.get(view) != state || isHostFinished(view)) {
                clearQueue(view);
                return;
            }
            if (view.isComputingLayout()) {
                Runnable first = state.tasks.peekFirst();
                if (first instanceof BarrierTask barrier) {
                    bumpBarrierRetry(barrier);
                    scheduleBarrierRetries(barrier);
                } else {
                    state.deferFrames = Math.min(MAX_DEFER_FRAMES, state.deferFrames + 1);
                    scheduleDrain(view, state, state.deferFrames);
                }
                return;
            }
            Runnable next = state.tasks.peekFirst();
            if (next instanceof BarrierTask barrier) {
                if (!drainBarrier(state, barrier)) return;
                continue;
            }
            state.tasks.pollFirst();
            boolean previous = state.executingCurrent;
            state.executingCurrent = true;
            try {
                next.run();
            } finally {
                state.executingCurrent = previous;
            }
        }
        cleanupIfIdle(view, state);
    }

    private static boolean drainBarrier(@NonNull QueueState currentState, @NonNull BarrierTask barrier) {
        if (barrier.cancelled) {
            currentState.tasks.pollFirst();
            return true;
        }
        for (RecyclerView view : barrier.views) {
            if (!isHostFinished(view)) continue;
            cancelBarrier(barrier);
            return true;
        }
        for (RecyclerView view : barrier.views) {
            QueueState state = PENDING.get(view);
            if (state == null || state.tasks.peekFirst() != barrier || view.isComputingLayout()) {
                bumpBarrierRetry(barrier);
                scheduleBarrierRetries(barrier);
                return false;
            }
        }
        QueueState[] states = new QueueState[barrier.views.length];
        boolean[] previous = new boolean[barrier.views.length];
        for (int i = 0; i < barrier.views.length; i++) {
            states[i] = PENDING.get(barrier.views[i]);
            previous[i] = states[i].executingCurrent;
            states[i].tasks.pollFirst();
            states[i].executingCurrent = true;
        }
        try {
            barrier.action.run();
        } finally {
            for (int i = 0; i < states.length; i++) {
                states[i].executingCurrent = previous[i];
            }
        }
        for (int i = 0; i < barrier.views.length; i++) {
            cleanupIfIdle(barrier.views[i], states[i]);
            QueueState state = PENDING.get(barrier.views[i]);
            if (state != null && !state.tasks.isEmpty()) scheduleDrain(barrier.views[i], state, 0);
        }
        return true;
    }

    private static void bumpBarrierRetry(@NonNull BarrierTask barrier) {
        barrier.retryFrames = Math.min(MAX_DEFER_FRAMES, barrier.retryFrames + 1);
    }

    private static void scheduleBarrierRetries(@NonNull BarrierTask barrier) {
        for (RecyclerView view : barrier.views) {
            QueueState state = PENDING.get(view);
            if (state == null || state.tasks.isEmpty()) continue;
            scheduleDrain(view, state, barrier.retryFrames);
        }
    }

    private static void cancelBarrier(@NonNull BarrierTask barrier) {
        barrier.cancelled = true;
        for (RecyclerView view : barrier.views) {
            QueueState state = PENDING.get(view);
            if (state == null) continue;
            while (state.tasks.removeFirstOccurrence(barrier)) {
                // Remove every copy in case a caller re-entered before cancellation.
            }
            if (isHostFinished(view)) clearQueue(view);
            else if (!state.tasks.isEmpty()) scheduleDrain(view, state, 0);
            else cleanupIfIdle(view, state);
        }
    }

    private static void cancelBarriersFor(@NonNull RecyclerView view) {
        List<RecyclerView> reschedule = new ArrayList<>();
        List<RecyclerView> cleanup = new ArrayList<>();
        for (Map.Entry<RecyclerView, QueueState> entry : PENDING.entrySet()) {
            RecyclerView owner = entry.getKey();
            QueueState state = entry.getValue();
            boolean removed = false;
            for (Runnable task : new ArrayList<>(state.tasks)) {
                if (!(task instanceof BarrierTask barrier) || !barrier.includes(view)) continue;
                barrier.cancelled = true;
                while (state.tasks.removeFirstOccurrence(barrier)) removed = true;
            }
            if (!removed) continue;
            if (state.tasks.isEmpty() && !state.scheduled && !state.executingCurrent) cleanup.add(owner);
            else if (!state.tasks.isEmpty()) reschedule.add(owner);
        }
        for (RecyclerView owner : cleanup) PENDING.remove(owner);
        for (RecyclerView owner : reschedule) {
            QueueState state = PENDING.get(owner);
            if (state != null) scheduleDrain(owner, state, 0);
        }
    }

    private static void cleanupIfIdle(@NonNull RecyclerView view, @NonNull QueueState state) {
        if (state.tasks.isEmpty() && !state.scheduled && !state.executingCurrent && PENDING.get(view) == state) PENDING.remove(view);
    }

    private static void clearQueue(@NonNull RecyclerView view) {
        QueueState state = PENDING.remove(view);
        if (state == null) return;
        Runnable callback = state.scheduledCallback;
        if (callback != null) {
            view.removeCallbacks(callback);
            MAIN_HANDLER.removeCallbacks(callback);
        }
        state.tasks.clear();
        state.scheduled = false;
        state.scheduledCallback = null;
        state.deferFrames = 0;
        state.executingCurrent = false;
    }

    private static void postDelayed(@NonNull RecyclerView view, @NonNull Runnable task, long delay) {
        if (view.isAttachedToWindow()) view.postDelayed(task, delay);
        else MAIN_HANDLER.postDelayed(task, delay);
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
