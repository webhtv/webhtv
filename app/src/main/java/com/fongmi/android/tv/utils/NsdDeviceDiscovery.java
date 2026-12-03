package com.fongmi.android.tv.utils;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Process;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.diagnostics.StartupTrace;
import com.github.catvod.Proxy;
import com.github.catvod.crawler.SpiderDebug;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class NsdDeviceDiscovery {

    private static final String SERVICE_TYPE = "_webhtv._tcp.";

    private static final RegistrationPreparation<NsdManager> registrationPreparation = new RegistrationPreparation<>(
            Task::execute, App::post, NsdDeviceDiscovery::getManager, error -> logFailure("register", error));
    private static NsdManager.RegistrationListener registration;
    private static NsdManager registrationManager;

    private final Listener listener;
    private NsdManager.DiscoveryListener discovery;
    private WifiManager.MulticastLock lock;

    public NsdDeviceDiscovery(Listener listener) {
        this.listener = listener;
    }

    public static synchronized void register() {
        if (registration != null || Proxy.getPort() <= 0) return;
        if (Util.isLeanback()) {
            long requestedAt = StartupTrace.begin();
            registrationPreparation.request(manager -> registerPrepared(manager, requestedAt));
            return;
        }
        NsdManager manager;
        try {
            manager = getManager();
        } catch (RuntimeException error) {
            logFailure("register", error);
            return;
        }
        registerPrepared(manager, -1);
    }

    private static synchronized void registerPrepared(NsdManager manager, long requestedAt) {
        int port = Proxy.getPort();
        if (registration != null || port <= 0) return;
        long submitAt = requestedAt >= 0 ? StartupTrace.begin() : -1;
        NsdServiceInfo service = new NsdServiceInfo();
        service.setServiceName("WebHTV-" + Util.getDeviceName());
        service.setServiceType(SERVICE_TYPE);
        service.setPort(port);
        NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
            @Override
            public void onServiceRegistered(NsdServiceInfo serviceInfo) {
                if (requestedAt >= 0 && isCurrentRegistration(this)) recordRegistration("registered", requestedAt);
            }

            @Override
            public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                clearRegistration(this);
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo serviceInfo) {
                clearRegistration(this);
            }

            @Override
            public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
            }
        };
        registration = listener;
        registrationManager = manager;
        RuntimeException failure = captureFailure(() -> manager.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener));
        if (failure == null) {
            recordRegistration("submit", submitAt);
        } else {
            clearRegistration(listener);
            logFailure("register", failure);
        }
    }

    private static synchronized boolean isCurrentRegistration(NsdManager.RegistrationListener listener) {
        return registration == listener;
    }

    private static synchronized void clearRegistration(NsdManager.RegistrationListener listener) {
        if (registration != listener) return;
        registration = null;
        registrationManager = null;
    }

    private static void recordRegistration(String phase, long start) {
        if (start < 0) return;
        long now = StartupTrace.begin();
        if (now >= start) SpiderDebug.log("startup", "nsd-startup-v1 pid=%d phase=%s duration_us=%d",
                Process.myPid(), phase, (now - start) / 1000);
    }

    public static synchronized void unregister() {
        registrationPreparation.cancel();
        NsdManager.RegistrationListener listener = registration;
        if (listener == null) return;
        NsdManager manager = registrationManager;
        clearRegistration(listener);
        try {
            manager.unregisterService(listener);
        } catch (Exception ignored) {
        }
    }

    public void start() {
        stop();
        RuntimeException lockFailure = captureFailure(this::acquireLock);
        if (lockFailure != null) {
            releaseLock();
            logFailure("multicast-lock", lockFailure);
            return;
        }
        discovery = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String serviceType) {
            }

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                if (SERVICE_TYPE.equals(serviceInfo.getServiceType())) resolve(serviceInfo);
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                stop();
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
            }
        };
        RuntimeException failure = captureFailure(() -> getManager().discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery));
        if (failure == null) return;
        discovery = null;
        releaseLock();
        logFailure("discover", failure);
    }

    public void stop() {
        if (discovery != null) {
            try {
                getManager().stopServiceDiscovery(discovery);
            } catch (Exception ignored) {
            }
            discovery = null;
        }
        releaseLock();
    }

    private void resolve(NsdServiceInfo serviceInfo) {
        RuntimeException failure = captureFailure(() -> getManager().resolveService(serviceInfo, new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
            }

            @Override
            public void onServiceResolved(NsdServiceInfo serviceInfo) {
                if (serviceInfo.getHost() == null || serviceInfo.getPort() <= 0) return;
                final String url = "http://" + serviceInfo.getHost().getHostAddress() + ":" + serviceInfo.getPort();
                String raw = serviceInfo.getServiceName();
                final String name = raw != null && raw.startsWith("WebHTV-") ? raw.substring("WebHTV-".length()) : raw;
                App.post(() -> listener.onServiceFound(name, url));
            }
        }));
        logFailure("resolve", failure);
    }

    private void acquireLock() {
        WifiManager manager = (WifiManager) App.get().getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (manager == null) return;
        lock = manager.createMulticastLock("webhtv-nsd");
        lock.setReferenceCounted(false);
        lock.acquire();
    }

    private void releaseLock() {
        if (lock == null) return;
        try {
            if (lock.isHeld()) lock.release();
        } catch (Exception ignored) {
        }
        lock = null;
    }

    static RuntimeException captureFailure(Runnable operation) {
        try {
            operation.run();
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    private static void logFailure(String operation, RuntimeException failure) {
        if (failure == null) return;
        try {
            SpiderDebug.log("nsd-" + operation, failure);
        } catch (RuntimeException ignored) {
        }
    }

    private static NsdManager getManager() {
        return (NsdManager) App.get().getSystemService(Context.NSD_SERVICE);
    }

    static final class RegistrationPreparation<T> {
        private final Executor worker;
        private final Executor owner;
        private final Supplier<T> lookup;
        private final Consumer<RuntimeException> reportFailure;
        private final AtomicReference<Object> pending = new AtomicReference<>();

        RegistrationPreparation(Executor worker, Executor owner, Supplier<T> lookup, Consumer<RuntimeException> reportFailure) {
            this.worker = worker;
            this.owner = owner;
            this.lookup = lookup;
            this.reportFailure = reportFailure;
        }

        void request(Consumer<T> ready) {
            Object ticket = new Object();
            if (!pending.compareAndSet(null, ticket)) return;
            try {
                worker.execute(() -> prepare(ticket, ready));
            } catch (RuntimeException error) {
                fail(ticket, error);
            }
        }

        void cancel() {
            pending.set(null);
        }

        private void prepare(Object ticket, Consumer<T> ready) {
            if (pending.get() != ticket) return;
            T service;
            try {
                service = lookup.get();
            } catch (RuntimeException error) {
                deliver(ticket, () -> reportFailure.accept(error));
                return;
            }
            deliver(ticket, () -> ready.accept(service));
        }

        private void deliver(Object ticket, Runnable action) {
            if (pending.get() != ticket) return;
            try {
                owner.execute(() -> {
                    if (pending.compareAndSet(ticket, null)) action.run();
                });
            } catch (RuntimeException error) {
                fail(ticket, error);
            }
        }

        private void fail(Object ticket, RuntimeException error) {
            if (pending.compareAndSet(ticket, null)) reportFailure.accept(error);
        }
    }

    public interface Listener {

        void onServiceFound(String url);

        /** 带设备名（注册时的 "WebHTV-设备名" 去掉前缀），列表里显示"设备名 + IP"用。 */
        default void onServiceFound(String name, String url) {
            onServiceFound(url);
        }
    }
}
