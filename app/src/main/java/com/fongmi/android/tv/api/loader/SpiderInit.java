package com.fongmi.android.tv.api.loader;

import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class SpiderInit {

    @FunctionalInterface
    interface Initializer {
        void init(Spider spider) throws Exception;
    }

    static Spider load(ConcurrentHashMap<String, Spider> spiders, String key,
                       Callable<Spider> factory, Initializer initializer, Consumer<Throwable> log) {
        Spider result = spiders.computeIfAbsent(key, ignored -> create(factory, initializer, log, () -> false));
        return result != null ? result : new SpiderNull();
    }

    static Spider create(Callable<Spider> factory, Initializer initializer, Consumer<Throwable> log) {
        return create(factory, initializer, log, () -> false);
    }

    static Spider create(Callable<Spider> factory, Initializer initializer, Consumer<Throwable> log,
                         BooleanSupplier closed) {
        Spider spider = null;
        try {
            spider = Objects.requireNonNull(factory.call(), "Spider factory returned null");
            if (closed.getAsBoolean()) {
                destroyLate(spider, log);
                return null;
            }
            initializer.init(spider);
            return spider;
        } catch (Throwable failure) {
            if (spider != null) {
                try {
                    spider.destroy();
                } catch (Throwable cleanup) {
                    suppress(failure, cleanup);
                } finally {
                    try { spider.closeWasm(); } catch (Throwable cleanup) { suppress(failure, cleanup); }
                }
            }
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            report(failure, log);
            return null;
        }
    }

    static void destroyLate(Spider spider, Consumer<Throwable> log) {
        Throwable failure = null;
        try { spider.destroy(); } catch (Throwable error) { failure = error; }
        try { spider.closeWasm(); } catch (Throwable error) {
            if (failure == null) failure = error; else suppress(failure, error);
        }
        if (failure != null) report(failure, log);
    }

    static void report(Throwable failure, Consumer<Throwable> log) {
        try { log.accept(failure); } catch (Throwable diagnostic) {
            suppress(failure, diagnostic);
            printBestEffort(failure);
        }
    }

    private static void printBestEffort(Throwable failure) {
        try {
            failure.printStackTrace();
        } catch (Throwable ignored) {
        }
    }
    private static void suppress(Throwable failure, Throwable secondary) {
        if (failure == secondary) return;
        try {
            failure.addSuppressed(secondary);
        } catch (Throwable ignored) {
            printBestEffort(secondary);
        }
    }
}
