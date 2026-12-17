package com.fongmi.android.tv.lanmesh;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.room.InvalidationTracker;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.playback.ViewingRecordSyncStore;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.webdav.SyncAggregateAdapter;
import com.fongmi.android.tv.webdav.SyncCoordinator;
import com.fongmi.android.tv.webdav.SyncReplicaStore;
import com.fongmi.android.tv.webdav.WebDavCredentialStore;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;
import com.github.catvod.utils.Prefers;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class LanMeshSyncManager {
    private static final String TAG = "LanMesh";
    private static final String REPLICA_KEY_ALIAS = "webhtv.sync.replica.v1";
    private static final long DEBOUNCE_MS = 3_000L;
    private static final long BACKGROUND_FLUSH_GRACE_MS = 15_000L;
    private static final long PERIODIC_FILE_SCAN_MS = 5L * 60_000L;

    public interface Callback {
        void onComplete(boolean success, String message);
    }

    public interface StatusListener {
        void onStatusChanged(Status status);
    }

    public static final class Status {
        public final boolean enabled;
        public final boolean active;
        public final boolean syncing;
        public final boolean pausedByIncognito;
        public final boolean persistent;
        public final String groupName;
        public final String groupId;
        public final int listeningPort;
        public final long lastSuccessMs;
        public final int lastReceived;
        public final int lastDeleted;
        public final int lastFiles;
        public final String lastMessage;
        public final List<LanMeshPeerStore.Peer> peers;

        public Status(boolean enabled, boolean active, boolean syncing, boolean pausedByIncognito, boolean persistent,
                      String groupName, String groupId, int listeningPort, long lastSuccessMs,
                      int lastReceived, int lastDeleted, int lastFiles, String lastMessage,
                      List<LanMeshPeerStore.Peer> peers) {
            this.enabled = enabled;
            this.active = active;
            this.syncing = syncing;
            this.pausedByIncognito = pausedByIncognito;
            this.persistent = persistent;
            this.groupName = groupName;
            this.groupId = groupId;
            this.listeningPort = listeningPort;
            this.lastSuccessMs = lastSuccessMs;
            this.lastReceived = lastReceived;
            this.lastDeleted = lastDeleted;
            this.lastFiles = lastFiles;
            this.lastMessage = lastMessage;
            this.peers = Collections.unmodifiableList(new ArrayList<>(peers));
        }

        public int onlineCount() {
            int count = 0;
            for (LanMeshPeerStore.Peer peer : peers) if (peer.online) count++;
            return count;
        }
    }

    private static final LanMeshSyncManager INSTANCE = new LanMeshSyncManager();
    public static LanMeshSyncManager get() { return INSTANCE; }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<StatusListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean pendingDirty = new AtomicBoolean();
    private final AtomicLong historyEpoch = new AtomicLong();
    private final Runnable debouncedSync = () -> triggerSync(null, null);
    private final Runnable periodicScan = this::onPeriodicScan;
    private final Runnable stopAfterBackgroundFlush = this::finishBackgroundFlush;

    private boolean foreground;
    private boolean persistentActive;
    private boolean networkAvailable = true;
    private boolean observersRegistered;
    private boolean syncing;
    private long generation;
    private int listeningPort;
    private int lastReceived;
    private int lastDeleted;
    private int lastFiles;
    private String lastMessage = "";
    private volatile String lastLocalDigest = "";
    private volatile String localActorId = "";

    private LanMeshProcess activeProcess;
    private LanMeshDiscovery activeDiscovery;
    private LanMeshPeerStore peerStore;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener = (prefs, key) -> {
        boolean history = "viewing_record_sync_enabled".equals(key);
        boolean privacy = "incognito".equals(key);
        if (history) historyEpoch.incrementAndGet();
        if (privacy) {
            main.post(this::reload);
            return;
        }
        if (!history && SyncCoordinator.isApplying(SyncCoordinator.CHANNEL_LAN_MESH)) return;
        onLocalChange();
    };

    private final InvalidationTracker.Observer dbObserver = new InvalidationTracker.Observer(
            "Config", "Site", "Live", "History", "Keep", "Track", "Device") {
        @Override
        public void onInvalidated(@NonNull Set<String> tables) {
            if (SyncCoordinator.isApplying(SyncCoordinator.CHANNEL_LAN_MESH)) return;
            onLocalChange();
        }
    };

    private LanMeshSyncManager() {}

    public void addListener(StatusListener listener) {
        if (listener == null) return;
        listeners.addIfAbsent(listener);
        Status current = status();
        main.post(() -> listener.onStatusChanged(current));
    }

    public void removeListener(StatusListener listener) {
        if (listener != null) listeners.remove(listener);
    }

    public synchronized void onForeground() {
        foreground = true;
        main.removeCallbacks(stopAfterBackgroundFlush);
        ensureObservers();
        reconcileRuntime();
        if (isActiveLocked()) {
            schedulePeriodicScan();
            triggerSync(null, null);
        }
        notifyListeners();
    }

    public synchronized void onBackground() {
        foreground = false;
        main.removeCallbacks(periodicScan);
        if (persistentActive) {
            if (isActiveLocked()) triggerSync(null, null);
            notifyListeners();
            return;
        }
        if (isActiveLocked()) {
            // 15-second background-exit flush grace before tearing down discovery & server hold
            triggerSync(null, null);
            main.removeCallbacks(stopAfterBackgroundFlush);
            main.postDelayed(stopAfterBackgroundFlush, BACKGROUND_FLUSH_GRACE_MS);
        } else {
            teardownRuntimeLocked();
        }
        notifyListeners();
    }

    public synchronized void setPersistentActive(boolean active) {
        persistentActive = active;
        main.removeCallbacks(stopAfterBackgroundFlush);
        if (active) ensureObservers();
        reconcileRuntime();
        if (active && isActiveLocked()) {
            schedulePeriodicScan();
            triggerSync(null, null);
        }
        notifyListeners();
    }

    public synchronized void onNetworkChanged(boolean lanAvailable) {
        networkAvailable = lanAvailable;
        reconcileRuntime();
        if (lanAvailable && isActiveLocked()) triggerSync(null, null);
        notifyListeners();
    }

    public synchronized void reload() {
        generation++;
        main.removeCallbacks(debouncedSync);
        main.removeCallbacks(stopAfterBackgroundFlush);
        teardownRuntimeLocked();
        reconcileRuntime();
        if (isActiveLocked()) {
            schedulePeriodicScan();
            triggerSync(null, null);
        }
        notifyListeners();
    }

    public synchronized void leaveGroupAndReset() throws Exception {
        generation++;
        teardownRuntimeLocked();
        peerStore().clear();
        LanMeshSettings.leaveGroup();
        lastLocalDigest = "";
        lastReceived = 0;
        lastDeleted = 0;
        lastFiles = 0;
        lastMessage = "";
        notifyListeners();
    }

    public void addManualPeer(String host, int port, String name) {
        LanMeshPeerStore.Peer added = peerStore().addManual(host, port, name);
        if (added == null) throw new IllegalArgumentException("Invalid private LAN address or port");
        notifyListeners();
        triggerSync(added, null);
    }

    public void removePeer(String peerId) {
        peerStore().remove(peerId);
        notifyListeners();
    }

    public void syncNow(Callback callback) {
        triggerSync(null, callback);
    }

    public synchronized Status status() {
        LanMeshSettings.Options options = safeOptions();
        boolean incognito = Setting.isIncognito();
        return new Status(
                options.enabled,
                isActiveLocked(),
                syncing,
                incognito,
                options.persistentService,
                options.groupName,
                options.groupId(),
                listeningPort,
                safeLastSuccess(),
                lastReceived,
                lastDeleted,
                lastFiles,
                lastMessage,
                options.hasGroup() ? peerStore().all() : Collections.emptyList());
    }

    private synchronized void finishBackgroundFlush() {
        if (foreground || persistentActive) return;
        teardownRuntimeLocked();
        notifyListeners();
    }

    private synchronized void onLocalChange() {
        if (!isActiveLocked()) return;
        pendingDirty.set(true);
        main.removeCallbacks(debouncedSync);
        main.postDelayed(debouncedSync, DEBOUNCE_MS);
    }

    private synchronized void onPeriodicScan() {
        if (!isActiveLocked()) return;
        triggerSync(null, null);
        schedulePeriodicScan();
    }

    private void schedulePeriodicScan() {
        main.removeCallbacks(periodicScan);
        main.postDelayed(periodicScan, PERIODIC_FILE_SCAN_MS);
    }

    private synchronized boolean isActiveLocked() {
        return activeProcess != null && listeningPort > 0 && !Setting.isIncognito();
    }

    private synchronized void ensureObservers() {
        if (observersRegistered) return;
        try {
            Prefers.getPrefers().registerOnSharedPreferenceChangeListener(prefListener);
            AppDatabase.get().getInvalidationTracker().addObserver(dbObserver);
            observersRegistered = true;
        } catch (Exception e) {
            Log.w(TAG, "Failed to register sync observers", e);
        }
    }

    private synchronized LanMeshPeerStore peerStore() {
        if (peerStore == null) {
            peerStore = new LanMeshPeerStore(new File(com.github.catvod.Init.context().getNoBackupFilesDir(), "lan-mesh-peers.json"));
        }
        return peerStore;
    }

    private synchronized void reconcileRuntime() {
        LanMeshSettings.Options options = safeOptions();
        boolean shouldRun = (foreground || persistentActive) && networkAvailable
                && options.enabled && options.hasGroup() && !Setting.isIncognito();
        if (!shouldRun) {
            teardownRuntimeLocked();
            return;
        }
        if (activeProcess != null) return;
        final long token = ++generation;
        final byte[] secret = options.groupSecret();
        try {
            SyncReplicaStore replicas = replicaStore();
            String actor = resolveActorId(replicas);
            localActorId = actor;
            String deviceName = safeDeviceName();
            LanMeshProcess process = new LanMeshProcess(actor, deviceName, secret, createEndpoint(token));
            int port = Server.get().startLanMesh(process);
            if (port <= 0) {
                process.close();
                lastMessage = "Failed to start local HTTP server";
                return;
            }
            activeProcess = process;
            listeningPort = port;
            LanMeshDiscovery discovery = new LanMeshDiscovery(App.get(), secret, actor, deviceName, port, new LanMeshDiscovery.Listener() {
                @Override
                public void found(String host, int peerPort) {
                    if (!isTokenCurrent(token)) return;
                    if (peerPort == port && isSelfHost(host)) return;
                    // Never trust or mark online on unauthenticated discovery; probe first via authenticated handshake.
                    LanMeshPeerStore.Peer candidate = new LanMeshPeerStore.Peer(
                            LanMeshPeerStore.endpointKey(host, peerPort), "", host + ":" + peerPort,
                            host, peerPort, System.currentTimeMillis(), 0L, false, false);
                    triggerSync(candidate, null);
                }

                @Override
                public void lost(String host, int peerPort) {
                    if (!isTokenCurrent(token)) return;
                    String ep = LanMeshPeerStore.endpointKey(host, peerPort);
                    for (LanMeshPeerStore.Peer p : peerStore().all()) {
                        if (ep.equals(LanMeshPeerStore.endpointKey(p.host, p.port))) {
                            peerStore().markOffline(p.id);
                        }
                    }
                    notifyListeners();
                }
            });
            discovery.start();
            activeDiscovery = discovery;
        } catch (Exception e) {
            Log.w(TAG, "Failed to start LAN mesh runtime", e);
            lastMessage = e.getMessage() == null ? "LAN mesh startup failed" : e.getMessage();
            teardownRuntimeLocked();
        } finally {
            java.util.Arrays.fill(secret, (byte) 0);
        }
    }

    private synchronized void teardownRuntimeLocked() {
        main.removeCallbacks(debouncedSync);
        main.removeCallbacks(periodicScan);
        if (activeDiscovery != null) {
            try { activeDiscovery.close(); } catch (Exception ignored) {}
            activeDiscovery = null;
        }
        if (activeProcess != null) {
            LanMeshProcess p = activeProcess;
            activeProcess = null;
            try { Server.get().stopLanMesh(p); } catch (Exception ignored) {}
            try { p.close(); } catch (Exception ignored) {}
        }
        listeningPort = 0;
    }

    private LanMeshProcess.Endpoint createEndpoint(long token) {
        return new LanMeshProcess.Endpoint() {
            @Override
            public boolean allowed() {
                return isTokenCurrent(token) && !Setting.isIncognito();
            }

            @Override
            public Set<WebDavModule> modules() {
                return effectiveModules(safeOptions().modules);
            }

            @Override
            public LanMeshProtocol.Index index(Set<WebDavModule> requested) throws Exception {
                Set<WebDavModule> eff = effectiveModules(requested);
                try (SyncAggregateAdapter adapter = new SyncAggregateAdapter(() -> allowed());
                     LanMeshEngine engine = newEngine(adapter, () -> allowed())) {
                    LanMeshProtocol.Index idx = engine.snapshot(eff);
                    lastLocalDigest = LanMeshProtocol.digest(idx);
                    updateDiscoverySeq(idx.sequence());
                    return idx;
                }
            }

            @Override
            public byte[] object(String key, String version, long offset, int limit) throws Exception {
                try (SyncAggregateAdapter adapter = new SyncAggregateAdapter(() -> allowed());
                     LanMeshEngine engine = newEngine(adapter, () -> allowed())) {
                    return engine.object(key, version, offset, limit);
                }
            }

            @Override
            public void notified(String host, int port, String actor, String name, String digest) {
                if (!allowed()) return;
                LanMeshPeerStore.Peer peer = peerStore().upsert(new LanMeshPeerStore.Peer(
                        actor, actor, name, host, port, System.currentTimeMillis(), 0L, false, true));
                notifyListeners();
                if (peer != null && !digest.equals(lastLocalDigest)) {
                    triggerSync(peer, null);
                }
            }
        };
    }

    private void triggerSync(LanMeshPeerStore.Peer singleTarget, Callback callback) {
        final long token;
        final LanMeshSettings.Options options;
        final int myPort;
        synchronized (this) {
            options = safeOptions();
            if (!isActiveLocked() || !options.enabled || !options.hasGroup()) {
                postCallback(callback, false, Setting.isIncognito() ? "Incognito mode active" : "LAN mesh disabled");
                return;
            }
            if (syncing) {
                pendingDirty.set(true);
                postCallback(callback, false, "Sync already running");
                return;
            }
            syncing = true;
            pendingDirty.set(false);
            token = generation;
            myPort = listeningPort;
        }
        notifyListeners();
        SyncCoordinator.SERIAL.execute(() -> runSyncJob(token, options, myPort, singleTarget, callback));
    }

    private void runSyncJob(long token, LanMeshSettings.Options options, int myPort, LanMeshPeerStore.Peer singleTarget, Callback callback) {
        boolean anySuccess = false;
        int totalReceived = 0;
        int totalDeleted = 0;
        int totalFiles = 0;
        Set<WebDavModule> allChanged = EnumSet.noneOf(WebDavModule.class);
        Set<String> sourcePeers = new HashSet<>();
        String message = "";
        byte[] secret = options.groupSecret();
        try {
            if (!isTokenCurrent(token) || Setting.isIncognito()) {
                finishSync(token, false, 0, 0, 0, "Cancelled", callback);
                return;
            }
            Set<WebDavModule> effective = effectiveModules(options.modules);
            if (effective.isEmpty()) {
                finishSync(token, false, 0, 0, 0, "No modules selected", callback);
                return;
            }
            String beforeDigest = lastLocalDigest;
            String actor = localActorId;
            String deviceName = safeDeviceName();
            try (SyncAggregateAdapter adapter = new SyncAggregateAdapter(() -> isTokenCurrent(token));
                 LanMeshEngine engine = newEngine(adapter, () -> isTokenCurrent(token))) {
                LanMeshProtocol.Index localSnap = engine.snapshot(effective);
                String currentDigest = LanMeshProtocol.digest(localSnap);
                lastLocalDigest = currentDigest;
                updateDiscoverySeq(localSnap.sequence());

                List<LanMeshPeerStore.Peer> targets = singleTarget != null
                        ? Collections.singletonList(singleTarget)
                        : peerStore().all();
                for (LanMeshPeerStore.Peer peer : targets) {
                    if (!isTokenCurrent(token) || Setting.isIncognito()) break;
                    if (peer.port == myPort && isSelfHost(peer.host)) continue;
                    for (int attempt = 0; attempt < 2; attempt++) {
                        try (LanMeshClient client = new LanMeshClient(peer.host, peer.port, actor, deviceName, secret, peer.actorId)) {
                            LanMeshEngine.SyncResult res = engine.sync(client, effective);
                            adapter.finish(res.success);
                            if (res.success) {
                                anySuccess = true;
                                totalReceived += res.received;
                                totalDeleted += res.deleted;
                                totalFiles += res.files;
                                allChanged.addAll(res.changedModules);
                                if (res.received > 0 || res.deleted > 0) sourcePeers.add(client.peerId());
                                // Follow-up round if learned LOGIN_STATE preferences arrived
                                if (res.changedModules.contains(WebDavModule.LOGIN_STATE) && effective.contains(WebDavModule.LOGIN_STATE)) {
                                    LanMeshEngine.SyncResult follow = engine.sync(client, EnumSet.of(WebDavModule.LOGIN_STATE));
                                    adapter.finish(follow.success);
                                    if (follow.success) {
                                        totalReceived += follow.received;
                                        totalDeleted += follow.deleted;
                                        totalFiles += follow.files;
                                    }
                                }
                                LanMeshProtocol.Index afterSnap = engine.snapshot(effective);
                                currentDigest = LanMeshProtocol.digest(afterSnap);
                                lastLocalDigest = currentDigest;
                                updateDiscoverySeq(afterSnap.sequence());
                                peerStore().upsert(peer.withSynced(client.peerId(), client.peerName(), System.currentTimeMillis()));
                                // Drive reverse pull on peer if our local state has updates
                                try { client.notifyPeer(myPort, currentDigest); } catch (Exception ignored) {}
                                break;
                            } else {
                                message = res.warnings.isEmpty() ? "Sync completed with warnings" : res.warnings.get(0);
                                break;
                            }
                        } catch (Exception err) {
                            if (attempt == 0 && "Peer busy".equals(err.getMessage())) {
                                try { Thread.sleep(250L + ThreadLocalRandom.current().nextInt(500)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                                continue;
                            }
                            peerStore().markOffline(peer.id);
                            message = err.getMessage() == null ? "Peer unreachable" : err.getMessage();
                            break;
                        }
                    }
                }
                // Gossip to other online peers if our state advanced
                if (!currentDigest.isEmpty() && !currentDigest.equals(beforeDigest)) {
                    final String gossipDigest = currentDigest;
                    long jitter = 1000L + ThreadLocalRandom.current().nextInt(2000);
                    main.postDelayed(() -> gossipNotify(token, myPort, gossipDigest, sourcePeers), jitter);
                }
            }
            if (!allChanged.isEmpty()) dispatchRefreshes(allChanged);
            if (anySuccess) {
                LanMeshSettings.markSuccess(System.currentTimeMillis());
                message = "Sync complete";
            } else if (message.isEmpty()) {
                message = peerStore().all().isEmpty() ? "Waiting for peers on LAN" : "Up to date";
                anySuccess = true;
            }
        } catch (Exception e) {
            Log.w(TAG, "LAN mesh sync error", e);
            message = e.getMessage() == null ? "Sync error" : e.getMessage();
        } finally {
            java.util.Arrays.fill(secret, (byte) 0);
        }
        finishSync(token, anySuccess, totalReceived, totalDeleted, totalFiles, message, callback);
    }

    private void gossipNotify(long token, int myPort, String digest, Set<String> skipActors) {
        if (!isTokenCurrent(token) || Setting.isIncognito()) return;
        LanMeshSettings.Options options = safeOptions();
        if (!options.enabled || !options.hasGroup()) return;
        SyncCoordinator.SERIAL.execute(() -> {
            if (!isTokenCurrent(token) || Setting.isIncognito()) return;
            byte[] secret = options.groupSecret();
            try {
                String actor = localActorId;
                String name = safeDeviceName();
                for (LanMeshPeerStore.Peer peer : peerStore().all()) {
                    if (!peer.online || skipActors.contains(peer.actorId)) continue;
                    if (peer.port == myPort && isSelfHost(peer.host)) continue;
                    try (LanMeshClient client = new LanMeshClient(peer.host, peer.port, actor, name, secret, peer.actorId)) {
                        client.notifyPeer(myPort, digest);
                    } catch (Exception ignored) {}
                }
            } finally {
                java.util.Arrays.fill(secret, (byte) 0);
            }
        });
    }

    private void finishSync(long token, boolean success, int received, int deleted, int files, String message, Callback callback) {
        boolean reschedule;
        synchronized (this) {
            syncing = false;
            if (token == generation) {
                lastReceived = received;
                lastDeleted = deleted;
                lastFiles = files;
                lastMessage = message == null ? "" : message;
            }
            reschedule = pendingDirty.getAndSet(false) && isActiveLocked();
        }
        notifyListeners();
        postCallback(callback, success, message);
        if (reschedule) {
            main.removeCallbacks(debouncedSync);
            main.postDelayed(debouncedSync, token == generation ? DEBOUNCE_MS : 0L);
        }
    }

    private void dispatchRefreshes(Set<WebDavModule> changed) {
        main.post(() -> {
            if (changed.contains(WebDavModule.HISTORY)) RefreshEvent.history();
            if (changed.contains(WebDavModule.KEEP)) RefreshEvent.keep();
            if (changed.contains(WebDavModule.WALLPAPER)) {
                try { WallConfig.get().load(); } catch (Exception ignored) {}
            }
            if (changed.contains(WebDavModule.SETTINGS)) RefreshEvent.theme();
            if (changed.contains(WebDavModule.CONFIG) || changed.contains(WebDavModule.SPIDER)
                    || changed.contains(WebDavModule.WEB_HOME)) {
                RefreshEvent.home();
                RefreshEvent.live();
            }
        });
    }

    private synchronized void updateDiscoverySeq(long seq) {
        if (activeDiscovery != null) activeDiscovery.updateSequence(seq);
    }

    private synchronized boolean isTokenCurrent(long token) {
        return token == generation && activeProcess != null;
    }

    private void notifyListeners() {
        Status snapshot = status();
        for (StatusListener listener : listeners) main.post(() -> listener.onStatusChanged(snapshot));
    }

    private void postCallback(Callback callback, boolean success, String message) {
        if (callback != null) main.post(() -> callback.onComplete(success, message));
    }

    private LanMeshEngine newEngine(SyncAggregateAdapter adapter, java.util.function.BooleanSupplier allowed) {
        File workDir = new File(App.get().getNoBackupFilesDir(), "lan-mesh-cache");
        return new LanMeshEngine(workDir, replicaStore(), new ScopedAdapter(adapter), localActorId, allowed);
    }

    private SyncReplicaStore replicaStore() {
        return new SyncReplicaStore(new File(App.get().getNoBackupFilesDir(), "sync"),
                () -> WebDavCredentialStore.key(REPLICA_KEY_ALIAS),
                new File(App.get().getNoBackupFilesDir(), "lan-mesh-cache/objects"));
    }

    private static final class ScopedAdapter implements com.fongmi.android.tv.webdav.WebDavAdapter, LanMeshEngine.Scope, AutoCloseable {
        private final SyncAggregateAdapter delegate;
        private com.fongmi.android.tv.webdav.WebDavFileAdapter fallbackFiles;
        ScopedAdapter(SyncAggregateAdapter delegate) { this.delegate = delegate; }
        @Override public boolean accepts(String key, WebDavModule module) {
            if (key.startsWith("file/shared/") && !storageAvailable()) return false;
            return LanMeshScope.accepts(key, module, EnumSet.allOf(WebDavModule.class));
        }
        @Override public com.fongmi.android.tv.webdav.WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception {
            if (storageAvailable()) return delegate.capture(modules);
            var first = new com.fongmi.android.tv.webdav.WebDavDataAdapter().capture(modules);
            Set<WebDavModule> privateFiles = EnumSet.noneOf(WebDavModule.class);
            if (modules.contains(WebDavModule.MPV_CONFIG)) privateFiles.add(WebDavModule.MPV_CONFIG);
            if (modules.contains(WebDavModule.WALLPAPER)) privateFiles.add(WebDavModule.WALLPAPER);
            if (fallbackFiles == null) fallbackFiles = new com.fongmi.android.tv.webdav.WebDavFileAdapter();
            {
                var second = fallbackFiles.capture(privateFiles);
                var items = new java.util.LinkedHashMap<>(first.items);
                items.putAll(second.items);
                var complete = EnumSet.noneOf(WebDavModule.class);
                complete.addAll(first.completeModules);
                for (var module : privateFiles) if (!second.completeModules.contains(module)) complete.remove(module);
                var bindings = new HashSet<>(first.activeBindings); bindings.addAll(second.activeBindings);
                var warnings = new ArrayList<>(first.warnings); warnings.addAll(second.warnings);
                return new com.fongmi.android.tv.webdav.WebDavSnapshot(items, complete, warnings, bindings);
            }
        }
        @Override public com.fongmi.android.tv.webdav.WebDavApplyResult apply(java.util.Map<String, com.fongmi.android.tv.webdav.WebDavItem> upserts, Set<String> deletes, com.fongmi.android.tv.webdav.WebDavSnapshot expected) throws Exception { return delegate.apply(upserts, deletes, expected); }
        @Override public java.util.Map<String, com.fongmi.android.tv.webdav.WebDavJsonMaster.HistoryDeletion> historyDeletions(com.fongmi.android.tv.webdav.WebDavSnapshot expected) throws Exception { return delegate.historyDeletions(expected); }
        @Override public boolean mergeHistoryDeletions(java.util.Map<String, com.fongmi.android.tv.webdav.WebDavJsonMaster.HistoryDeletion> events, com.fongmi.android.tv.webdav.WebDavSnapshot expected) throws Exception { return delegate.mergeHistoryDeletions(events, expected); }
        @Override public boolean historyDeleted(com.fongmi.android.tv.webdav.WebDavItem item, java.util.Map<String, com.fongmi.android.tv.webdav.WebDavJsonMaster.HistoryDeletion> events) throws Exception { return delegate.historyDeleted(item, events); }
        @Override public void close() {
            if (fallbackFiles != null) fallbackFiles.close();
            delegate.close();
        }
    }

    private String resolveActorId(SyncReplicaStore store) throws Exception {
        SyncReplicaStore.State state = store.load(WebDavProtocolState.newId(), () -> {});
        return state.actor;
    }

    private static Set<WebDavModule> effectiveModules(Set<WebDavModule> source) {
        EnumSet<WebDavModule> copy = EnumSet.noneOf(WebDavModule.class);
        if (source != null) copy.addAll(source);
        if (!ViewingRecordSyncStore.isEnabled()) copy.remove(WebDavModule.HISTORY);
        if (!storageAvailable()) {
            copy.remove(WebDavModule.SPIDER);
            copy.remove(WebDavModule.WEB_HOME);
            copy.remove(WebDavModule.LOGIN_STATE);
        }
        return copy;
    }

    private static boolean storageAvailable() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) return android.os.Environment.isExternalStorageManager();
            android.content.Context context = com.github.catvod.Init.context();
            return context != null
                    && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException unavailable) { return false; }
    }

    private static LanMeshSettings.Options safeOptions() {
        try { return LanMeshSettings.get(); }
        catch (Exception e) { return LanMeshSettings.defaults(); }
    }

    private static long safeLastSuccess() {
        try { return LanMeshSettings.lastSuccess(); }
        catch (Exception e) { return 0L; }
    }

    private static String safeDeviceName() {
        try {
            String name = Util.getDeviceName();
            return name == null || name.trim().isEmpty() ? "WebHTV" : name.trim();
        } catch (Exception e) {
            return "WebHTV";
        }
    }

    private static boolean isSelfHost(String host) {
        if (host == null) return false;
        try {
            String local = com.github.catvod.utils.Util.getIp();
            return host.equals(local) || "127.0.0.1".equals(host) || "::1".equals(host);
        } catch (Exception e) {
            return false;
        }
    }
}
