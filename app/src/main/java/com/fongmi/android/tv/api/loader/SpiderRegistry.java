package com.fongmi.android.tv.api.loader;

import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Consumer;

final class SpiderRegistry {
    private final Map<String, Spider> spiders = new HashMap<>();
    private final Map<String, FutureTask<Spider>> loading = new HashMap<>();
    private final ThreadLocal<Set<String>> initializing = new ThreadLocal<>();
    private boolean closed;

    Spider get(String key, Callable<Spider> factory, SpiderInit.Initializer initializer, Consumer<Throwable> log) {
        Set<String> current = initializing.get();
        if (current != null && current.contains(key)) throw new IllegalStateException("Recursive update");
        FutureTask<Spider> task;
        synchronized (this) {
            if (closed) return new SpiderNull();
            Spider cached = spiders.get(key);
            if (cached != null) return cached;
            task = loading.computeIfAbsent(key, ignored -> new FutureTask<>(() -> createAndPublish(key, factory, initializer, log)));
        }
        task.run();
        try {
            Spider result = task.get();
            synchronized (this) { return closed || result == null ? new SpiderNull() : result; }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return new SpiderNull();
        } catch (CancellationException error) {
            return new SpiderNull();
        } catch (ExecutionException error) {
            SpiderInit.report(error.getCause() == null ? error : error.getCause(), log);
            return new SpiderNull();
        } finally {
            synchronized (this) { if (task.isDone()) loading.remove(key, task); }
        }
    }

    private Spider createAndPublish(String key, Callable<Spider> factory, SpiderInit.Initializer initializer, Consumer<Throwable> log) {
        Set<String> active = initializing.get();
        if (active == null) {
            active = new HashSet<>();
            initializing.set(active);
        }
        active.add(key);
        try {
            Spider spider = SpiderInit.create(factory, initializer, log, this::isClosed);
            if (spider == null) return null;
            synchronized (this) {
                if (!closed) { spiders.put(key, spider); return spider; }
            }
            SpiderInit.destroyLate(spider, log);
            return null;
        } finally {
            active.remove(key);
            if (active.isEmpty()) initializing.remove();
        }
    }

    synchronized boolean isClosed() { return closed; }

    synchronized Spider remove(String key) {
        Spider removed = spiders.remove(key);
        loading.remove(key);
        return removed;
    }

    synchronized Spider getIfPresent(String key) { return closed ? null : spiders.get(key); }

    synchronized boolean ifActive(String key, Spider expected, Runnable update) {
        if (closed || spiders.get(key) != expected) return false;
        update.run();
        return true;
    }

    synchronized Set<String> activeKeys() { return Set.copyOf(spiders.keySet()); }

    Runnable retire() {
        List<FutureTask<Spider>> pending;
        List<Spider> active;
        synchronized (this) {
            if (closed) return () -> {};
            closed = true;
            pending = new ArrayList<>(loading.values());
            active = new ArrayList<>(spiders.values());
            loading.clear();
            spiders.clear();
        }
        return () -> {
            for (FutureTask<Spider> task : pending) task.cancel(true);
            Throwable failure = null;
            for (Spider spider : active) {
                try { spider.destroy(); } catch (Throwable error) { failure = accumulate(failure, error); }
                finally {
                    try { spider.closeWasm(); } catch (Throwable error) { failure = accumulate(failure, error); }
                }
            }
            if (failure instanceof RuntimeException error) throw error;
            if (failure instanceof Error error) throw error;
        };
    }

    void clear() { retire().run(); }

    static Throwable accumulate(Throwable first, Throwable next) {
        if (first == null) return next;
        if (first != next) try { first.addSuppressed(next); } catch (Throwable ignored) {}
        return first;
    }
}
