package com.fongmi.android.tv.player.subtitle;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import okhttp3.Call;

/** One translation request, optionally bounded by a live cue deadline. */
public final class TranslationCancellation {
    private static final long LIVE_MILLIS = 2500;

    private final State state;
    private final boolean live;
    private final long deadline;

    public TranslationCancellation() {
        this(false, () -> true);
    }

    TranslationCancellation(boolean live, BooleanSupplier isCurrent) {
        this(new State(isCurrent), live, live ? deadlineAfter(LIVE_MILLIS) : 0);
    }

    private TranslationCancellation(State state, boolean live, long deadline) {
        this.state = state;
        this.live = live;
        this.deadline = deadline;
    }

    public void cancel() {
        state.cancelled = true;
        Call call = state.call.getAndSet(null);
        if (call != null) call.cancel();
    }

    public boolean isCancelled() {
        if (!state.cancelled && !state.current.getAsBoolean()) cancel();
        return state.cancelled || Thread.currentThread().isInterrupted();
    }

    public void check() throws IOException {
        if (isCancelled()) throw new IOException("Subtitle translation cancelled");
        if (remainingMillis() == 0) throw new SocketTimeoutException("Subtitle translation timed out");
    }

    public void track(@Nullable Call call) {
        state.call.set(call);
        if (call != null && (isCancelled() || remainingMillis() == 0)) {
            state.call.compareAndSet(call, null);
            call.cancel();
        }
    }

    public boolean isLive() {
        return live;
    }

    public long remainingMillis() {
        if (!live) return Long.MAX_VALUE;
        long nanos = deadline - System.nanoTime();
        return nanos <= 0 ? 0 : Math.max(1, TimeUnit.NANOSECONDS.toMillis(nanos));
    }

    TranslationCancellation limitedTo(long millis) {
        if (!live || millis >= remainingMillis()) return this;
        return new TranslationCancellation(state, true, deadlineAfter(millis));
    }

    private static long deadlineAfter(long millis) {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
    }

    private static final class State {
        final BooleanSupplier current;
        final AtomicReference<Call> call = new AtomicReference<>();
        volatile boolean cancelled;

        State(BooleanSupplier current) {
            this.current = current;
        }
    }
}
