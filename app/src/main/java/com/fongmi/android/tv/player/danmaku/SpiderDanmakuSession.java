package com.fongmi.android.tv.player.danmaku;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.media3.ui.danmaku.Danmaku;

import com.fongmi.android.tv.api.SiteApi;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

public final class SpiderDanmakuSession implements AutoCloseable {

    private static final int MAX_PENDING = 256;
    private static final int MAX_BATCH = 32;
    private static final long BATCH_INTERVAL_MS = 50L;
    private static final long NORMAL_LIVE_TTL_MS = 2_000L;
    private static final int MAX_TEXT_LENGTH = 4096;
    private static final int MAX_STATE_MESSAGE_LENGTH = 512;
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|wss?|spider)://[^\\s]+");
    private static final Pattern SECRET = Pattern.compile("(?i)(token|auth|cookie|pass(?:word)?|key)=([^&\\s]+)");

    private final Object lock = new Object();
    private final Listener listener;
    private final Subscriber subscriber;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), runnable -> {
        Thread thread = new Thread(runnable, "spider-danmaku-session");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.AbortPolicy());
    private final ArrayDeque<PendingDanmaku> pending = new ArrayDeque<>(MAX_PENDING);
    private final LongSupplier elapsedRealtime;
    private final Runnable stateDelivery = this::deliverState;
    private final Runnable batchDelivery = this::deliverBatch;

    private long generation;
    private long ownerToken;
    private long startingGeneration = -1L;
    private long subscriptionGeneration = -1L;
    private AutoCloseable subscription;
    private Uri requestedUri;
    private boolean active;
    private boolean closed;
    private boolean workerScheduled;
    private boolean statePosted;
    private boolean batchPosted;
    private StateEvent queuedState;

    public SpiderDanmakuSession(Listener listener) {
        this(listener, SiteApi::danmaku, SystemClock::elapsedRealtime);
    }

    SpiderDanmakuSession(Listener listener, Subscriber subscriber) {
        this(listener, subscriber, SystemClock::elapsedRealtime);
    }

    SpiderDanmakuSession(Listener listener, Subscriber subscriber, LongSupplier elapsedRealtime) {
        this.listener = java.util.Objects.requireNonNull(listener);
        this.subscriber = java.util.Objects.requireNonNull(subscriber);
        this.elapsedRealtime = java.util.Objects.requireNonNull(elapsedRealtime);
    }

    public void start(Uri uri, long sourceOwnerToken) {
        DanmakuUrlPolicy.SpiderSource source;
        try {
            source = DanmakuUrlPolicy.parseSpider(uri);
        } catch (IllegalArgumentException error) {
            synchronized (lock) {
                if (closed) return;
                generation++;
                ownerToken = sourceOwnerToken;
                active = false;
                requestedUri = null;
                clearPendingLocked();
                queueStateLocked(new StateEvent(generation, ownerToken, State.ERROR, "Invalid spider danmaku source"));
                scheduleWorkerLocked();
            }
            return;
        }
        synchronized (lock) {
            if (closed) return;
            generation++;
            ownerToken = sourceOwnerToken;
            requestedUri = uri;
            active = true;
            clearPendingLocked();
            queueStateLocked(new StateEvent(generation, ownerToken, State.CONNECTING, ""));
            scheduleWorkerLocked();
        }
    }

    public void stop() {
        synchronized (lock) {
            if (closed) return;
            if (!active && subscription == null && !workerScheduled && requestedUri == null) return;
            generation++;
            active = false;
            requestedUri = null;
            clearPendingLocked();
            queueStateLocked(new StateEvent(generation, ownerToken, State.STOPPED, ""));
            scheduleWorkerLocked();
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            generation++;
            active = false;
            closed = true;
            requestedUri = null;
            clearPendingLocked();
            queueStateLocked(new StateEvent(generation, ownerToken, State.CLOSED, ""));
            if (workerScheduled || subscription != null) scheduleWorkerLocked();
            else worker.shutdown();
        }
    }

    private void scheduleWorkerLocked() {
        if (workerScheduled) return;
        workerScheduled = true;
        try {
            worker.execute(this::drainSubscriptions);
        } catch (RejectedExecutionException error) {
            workerScheduled = false;
        }
    }

    private void drainSubscriptions() {
        while (true) {
            AutoCloseable previous = null;
            SubscribeRequest request = null;
            synchronized (lock) {
                if (subscription != null && (!active || subscriptionGeneration != generation)) {
                    previous = subscription;
                    subscription = null;
                    subscriptionGeneration = -1L;
                } else if (active && subscription == null && startingGeneration != generation) {
                    startingGeneration = generation;
                    request = new SubscribeRequest(generation, ownerToken, requestedUri);
                } else {
                    workerScheduled = false;
                    if (closed) worker.shutdown();
                    return;
                }
            }
            if (previous != null) {
                closeHandle(previous);
                continue;
            }
            if (request == null) continue;
            SubscribeRequest current = request;
            AutoCloseable handle = null;
            Throwable failure = null;
            try {
                handle = subscriber.subscribe(current.uri, item -> accept(current, item));
                if (handle == null) throw new IllegalStateException("Spider returned no subscription handle");
            } catch (Throwable error) {
                failure = error;
            }
            boolean stale;
            synchronized (lock) {
                stale = closed || !active || generation != request.generation || ownerToken != request.ownerToken;
                if (!stale && failure == null) {
                    subscription = handle;
                    subscriptionGeneration = request.generation;
                } else if (!stale) {
                    generation++;
                    active = false;
                    requestedUri = null;
                    clearPendingLocked();
                    String message = failure instanceof UnsupportedOperationException ? "Spider does not support live danmaku" : "Spider danmaku subscription failed";
                    queueStateLocked(new StateEvent(generation, ownerToken, State.ERROR, message));
                }
            }
            if (stale && handle != null) closeHandle(handle);
        }
    }

    private void accept(SubscribeRequest request, JSONObject item) {
        synchronized (lock) {
            if (closed || !active || generation != request.generation || ownerToken != request.ownerToken) return;
        }
        if (item == null) return;
        if (item.has("state")) {
            StateMessage message;
            try {
                message = parseState(item);
            } catch (IllegalArgumentException error) {
                fail(request, "Invalid spider danmaku state");
                return;
            }
            if (message.state == State.ERROR) {
                fail(request, message.message.isEmpty() ? "Spider danmaku error" : message.message);
            } else {
                synchronized (lock) {
                    if (isCurrentLocked(request)) queueStateLocked(new StateEvent(generation, ownerToken, message.state, message.message));
                }
            }
            return;
        }
        Danmaku danmaku;
        try {
            danmaku = parseItem(item);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        synchronized (lock) {
            if (!isCurrentLocked(request)) return;
            if (pending.size() == MAX_PENDING) pending.removeFirst();
            long now = elapsedRealtime.getAsLong();
            long expiry = now > Long.MAX_VALUE - NORMAL_LIVE_TTL_MS ? Long.MAX_VALUE : now + NORMAL_LIVE_TTL_MS;
            danmaku.setLiveExpiryElapsedRealtimeMs(expiry);
            pending.addLast(new PendingDanmaku(danmaku, expiry));
            if (!batchPosted) {
                batchPosted = mainHandler.postDelayed(batchDelivery, BATCH_INTERVAL_MS);
                if (!batchPosted) pending.clear();
            }
        }
    }

    private void fail(SubscribeRequest request, String message) {
        synchronized (lock) {
            if (!isCurrentLocked(request)) return;
            generation++;
            active = false;
            requestedUri = null;
            clearPendingLocked();
            queueStateLocked(new StateEvent(generation, ownerToken, State.ERROR, safeMessage(message)));
            scheduleWorkerLocked();
        }
    }

    static Danmaku parseItem(JSONObject item) {
        if (!(item.opt("text") instanceof String text) || text.isBlank() || text.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("Invalid spider danmaku text");
        }
        int type = (int) number(item, "type", Danmaku.TYPE_SCROLL);
        double rawType = number(item, "type", Danmaku.TYPE_SCROLL);
        if (rawType != type || (type != Danmaku.TYPE_SCROLL && type != Danmaku.TYPE_BOTTOM && type != Danmaku.TYPE_TOP && type != Danmaku.TYPE_REVERSE)) {
            throw new IllegalArgumentException("Invalid spider danmaku type");
        }
        double rawSize = number(item, "size", 0d);
        if (rawSize < 0d || rawSize > 96d) throw new IllegalArgumentException("Invalid spider danmaku size");
        int color = rgb(number(item, "color", 0xffffff));
        int[] colors = parseColors(item);
        Danmaku danmaku = new Danmaku(text, 0L, type, color, (float) rawSize);
        danmaku.sourceGradientColors = colors;
        return danmaku;
    }

    private static StateMessage parseState(JSONObject item) {
        if (item.has("text") || !(item.opt("state") instanceof String value)) throw new IllegalArgumentException("Invalid spider danmaku state");
        State state = switch (value) {
            case "ready" -> State.READY;
            case "retrying" -> State.RETRYING;
            case "error" -> State.ERROR;
            default -> throw new IllegalArgumentException("Invalid spider danmaku state");
        };
        String message = "";
        if (item.has("msg")) {
            if (!(item.opt("msg") instanceof String valueMessage) || valueMessage.length() > MAX_STATE_MESSAGE_LENGTH) {
                throw new IllegalArgumentException("Invalid spider danmaku state message");
            }
            message = safeMessage(valueMessage);
        }
        return new StateMessage(state, message);
    }

    private static double number(JSONObject item, String key, double defaultValue) {
        if (!item.has(key)) return defaultValue;
        Object value = item.opt(key);
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())) throw new IllegalArgumentException("Invalid spider danmaku " + key);
        return number.doubleValue();
    }

    private static int rgb(double value) {
        if (value < 0d || value > 0xffffff || value != Math.rint(value)) throw new IllegalArgumentException("Invalid spider danmaku color");
        return 0xff000000 | (int) value;
    }

    private static int[] parseColors(JSONObject item) {
        if (!item.has("colors")) return null;
        Object value = item.opt("colors");
        if (!(value instanceof JSONArray colors) || colors.length() < 2 || colors.length() > 8) throw new IllegalArgumentException("Invalid spider danmaku gradient");
        int[] result = new int[colors.length()];
        for (int i = 0; i < colors.length(); i++) {
            Object color = colors.opt(i);
            if (!(color instanceof Number number) || !Double.isFinite(number.doubleValue())) throw new IllegalArgumentException("Invalid spider danmaku gradient color");
            result[i] = rgb(number.doubleValue());
        }
        return result;
    }

    private static String safeMessage(String message) {
        String safe = message == null ? "" : URL.matcher(message).replaceAll("[redacted]");
        safe = SECRET.matcher(safe).replaceAll("$1=[redacted]");
        return safe.length() <= MAX_STATE_MESSAGE_LENGTH ? safe : safe.substring(0, MAX_STATE_MESSAGE_LENGTH);
    }

    private void queueStateLocked(StateEvent event) {
        queuedState = event;
        if (statePosted) return;
        statePosted = mainHandler.post(stateDelivery);
        if (!statePosted) queuedState = null;
    }

    private void deliverState() {
        StateEvent event;
        synchronized (lock) {
            event = queuedState;
            queuedState = null;
            statePosted = false;
            if (event == null || event.generation != generation || event.ownerToken != ownerToken || (closed && event.state != State.CLOSED)) return;
        }
        if (!isCurrentStateEvent(event)) return;
        try { listener.onState(event.ownerToken, event.state, event.message); } catch (RuntimeException ignored) { }
    }

    private void deliverBatch() {
        long owner;
        long currentGeneration;
        List<Danmaku> batch;
        synchronized (lock) {
            batchPosted = false;
            if (closed || !active || pending.isEmpty()) return;
            owner = ownerToken;
            currentGeneration = generation;
            batch = new ArrayList<>(Math.min(MAX_BATCH, pending.size()));
            long now = elapsedRealtime.getAsLong();
            while (!pending.isEmpty() && pending.peekFirst().expiryMs <= now) pending.removeFirst();
            while (batch.size() < MAX_BATCH && !pending.isEmpty()) {
                PendingDanmaku next = pending.removeFirst();
                if (next.expiryMs > now) batch.add(next.item);
            }
            if (batch.isEmpty()) return;
            if (!pending.isEmpty()) {
                batchPosted = mainHandler.postDelayed(batchDelivery, BATCH_INTERVAL_MS);
                if (!batchPosted) pending.clear();
            }
        }
        if (!isCurrentBatch(owner, currentGeneration)) return;
        try { listener.onBatch(owner, Collections.unmodifiableList(batch)); } catch (RuntimeException ignored) { }
    }

    private boolean isCurrentStateEvent(StateEvent event) {
        synchronized (lock) {
            return event.generation == generation && event.ownerToken == ownerToken && (!closed || event.state == State.CLOSED);
        }
    }

    private boolean isCurrentBatch(long owner, long currentGeneration) {
        synchronized (lock) { return !closed && active && generation == currentGeneration && ownerToken == owner; }
    }

    private boolean isCurrentLocked(SubscribeRequest request) {
        return !closed && active && generation == request.generation && ownerToken == request.ownerToken;
    }

    private void clearPendingLocked() {
        pending.clear();
        if (batchPosted) mainHandler.removeCallbacks(batchDelivery);
        batchPosted = false;
    }

    private void closeHandle(AutoCloseable handle) {
        try {
            handle.close();
        } catch (Exception ignored) {
        }
    }

    private record SubscribeRequest(long generation, long ownerToken, Uri uri) {
    }

    private record StateEvent(long generation, long ownerToken, State state, String message) {
    }

    private record StateMessage(State state, String message) {
    }

    private record PendingDanmaku(Danmaku item, long expiryMs) {
    }

    @FunctionalInterface
    interface Subscriber {
        AutoCloseable subscribe(Uri uri, Consumer<JSONObject> emit) throws Exception;
    }

    public interface Listener {
        void onBatch(long sourceOwnerToken, List<Danmaku> items);

        void onState(long sourceOwnerToken, State state, String message);
    }

    public enum State {
        CONNECTING,
        READY,
        RETRYING,
        ERROR,
        STOPPED,
        CLOSED
    }
}
