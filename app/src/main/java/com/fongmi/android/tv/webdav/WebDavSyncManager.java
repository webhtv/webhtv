package com.fongmi.android.tv.webdav;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.room.InvalidationTracker;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.playback.ViewingRecordSyncStore;
import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.utils.Prefers;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WebDavSyncManager {
    public interface Callback { void onComplete(WebDavRunResult result); }
    private static final WebDavSyncManager INSTANCE = new WebDavSyncManager();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean foreground, running;
    private boolean pendingConflicts;
    private final java.util.concurrent.atomic.AtomicLong historyEpoch = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong lifecycleEpoch = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicBoolean pendingDirty = new java.util.concurrent.atomic.AtomicBoolean();
    private Aggregate aggregate;
    private volatile long generation;
    private long lastRun;
    private boolean observing;
    private volatile WebDavEngine engine;
    private WebDavSettings.Options engineOptions;
    private String engineEpoch;
    private Runnable automatic = () -> { };
    private final Runnable periodic = new Runnable() {
        @Override public void run() {
            if (!foreground) return;
            schedule();
            main.postDelayed(this, 15 * 60 * 1000L);
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener preferences = (prefs, key) -> {
        synchronized (this) {
            boolean history = "viewing_record_sync_enabled".equals(key);
            boolean privacy = "incognito".equals(key);
            if (history) historyEpoch.incrementAndGet();
            if (privacy) cancel();
            if (!history && !privacy && SyncCoordinator.isApplying(SyncCoordinator.CHANNEL_WEBDAV)) return;
            pendingDirty.set(true);
            long token = generation;
            main.post(() -> {
                synchronized (WebDavSyncManager.this) {
                    if (token != generation) return;
                    if (Setting.isIncognito()) cancel();
                    if (history || privacy) {
                        try { WebDavSettings.invalidatePrivacyBaseline(); } catch (Exception ignored) { cancel(); }
                    }
                    schedule();
                }
            });
        }
    };
    private final InvalidationTracker.Observer database = new InvalidationTracker.Observer("Config", "Site", "Live", "History", "Keep", "Track", "Device") {
        @Override public void onInvalidated(@NonNull Set<String> tables) { changed(); }
    };
    private synchronized void changed() {
        if (SyncCoordinator.isApplying(SyncCoordinator.CHANNEL_WEBDAV)) return;
        pendingDirty.set(true);
        postSchedule();
    }
    private WebDavSyncManager() { }
    public static WebDavSyncManager get() { return INSTANCE; }
    public boolean isRunning() { return running; }
    public synchronized void cancel() {
        generation++;
        main.removeCallbacks(automatic);
        if (engine != null) engine.cancel();
        engine = null;
        engineOptions = null;
        engineEpoch = null;
        pendingConflicts = false;
    }
    public void onForeground() {
        long token = generation;
        long lifecycle = lifecycleEpoch.incrementAndGet();
        main.post(() -> {
            if (lifecycle != lifecycleEpoch.get() || foreground) return;
            foreground = true;
            if (!observing) {
                Prefers.getPrefers().registerOnSharedPreferenceChangeListener(preferences);
                AppDatabase.get().getInvalidationTracker().addObserver(database);
                observing = true;
            }
            synchronized (WebDavSyncManager.this) {
                if (token == generation) {
                    if (running) pendingDirty.set(true);
                    schedule();
                }
                main.removeCallbacks(periodic);
                main.postDelayed(periodic, 15 * 60 * 1000L);
            }
        });
    }
    public synchronized void onBackground() {
        lifecycleEpoch.incrementAndGet();
        foreground = false;
        cancel();
        main.removeCallbacks(periodic);
    }
    static String namespace(WebDavSettings.Options options, String epoch) throws Exception {
        return WebDavRuntimePolicy.namespace(options.url, options.username, epoch + (options.encrypted ? ":encrypted" : ":plain"));
    }
    synchronized void settingsChanged(boolean modeChanged) {
        if (modeChanged) {
            cancel();
            pendingDirty.set(false);
            main.removeCallbacks(periodic);
            if (foreground) main.postDelayed(periodic, 15 * 60 * 1000L);
        } else postSchedule();
    }
    private void postSchedule() {
        long token = generation;
        main.post(() -> {
            synchronized (WebDavSyncManager.this) {
                if (token != generation) return;
                schedule();
            }
        });
    }
    private synchronized void schedule() {
        main.removeCallbacks(automatic);
        try {
            WebDavSettings.Options options = WebDavSettings.get();
            if (!running && !pendingConflicts && !options.url.isEmpty() && WebDavRuntimePolicy.automaticAllowed(foreground, options.automatic, Setting.isIncognito())) {
                long token = generation;
                automatic = () -> {
                    synchronized (WebDavSyncManager.this) {
                        if (token != generation || WebDavSettings.get() != options) return;
                        start(Collections.emptyMap(), null, true);
                    }
                };
                main.postDelayed(automatic, WebDavRuntimePolicy.delay(SystemClock.elapsedRealtime(), lastRun));
            }
        } catch (Exception ignored) { /* A manual open reports the unavailable encrypted store. */ }
    }
    public void sync(Callback callback) { main.post(() -> start(Collections.emptyMap(), callback, false)); }
    public void rebuild(Callback callback) { main.post(() -> start(Collections.emptyMap(), callback, false, true)); }
    public void resolve(Map<String, WebDavConflict.Choice> resolutions, Callback callback) {
        Map<String, WebDavConflict.Choice> copy = new HashMap<>(resolutions);
        main.post(() -> start(copy, callback, false));
    }
    private synchronized void start(Map<String, WebDavConflict.Choice> resolutions, Callback callback, boolean auto) {
        start(resolutions, callback, auto, false);
    }
    private synchronized void start(Map<String, WebDavConflict.Choice> resolutions, Callback callback, boolean auto, boolean rebuild) {
        if (running) { complete(callback, failure("busy")); return; }
        if (!foreground || Setting.isIncognito()) { complete(callback, failure("cancelled")); return; }
        WebDavSettings.Options options;
        try { WebDavSettings.refreshHistoryEligibility(); options = WebDavSettings.get(); WebDavSettings.validate(options); }
        catch (Exception failure) { complete(callback, failure("settings")); return; }
        if (auto && (!options.automatic || pendingConflicts)) return;
        if ((rebuild || !resolutions.isEmpty()) && (engine == null || engineOptions != options)) {
            complete(callback, failure("refresh")); return;
        }
        pendingDirty.set(false);
        running = true;
        lastRun = SystemClock.elapsedRealtime();
        main.removeCallbacks(automatic);
        long token = generation;
        long history = historyEpoch.get();
        boolean historySelected = options.modules.contains(WebDavModule.HISTORY) && ViewingRecordSyncStore.isEnabled();
        SyncCoordinator.SERIAL.execute(() -> execute(options, resolutions, callback, token, historySelected, history, rebuild));
    }
    private void execute(WebDavSettings.Options options, Map<String, WebDavConflict.Choice> resolutions, Callback callback, long token, boolean historySelected, long history, boolean rebuild) {
        WebDavRunResult result;
        Aggregate used = null;
        try {
            check(token);
            Set<WebDavModule> selected = EnumSet.noneOf(WebDavModule.class);
            selected.addAll(options.modules);
            if (!historySelected) selected.remove(WebDavModule.HISTORY);
            WebDavEngine current;
            synchronized (this) {
                check(token);
                String epoch = WebDavSettings.selectionEpoch();
                if (engine == null || engineOptions != options || !epoch.equals(engineEpoch) || aggregate.historySelected != historySelected || !aggregate.allowed()) {
                    if (rebuild || !resolutions.isEmpty()) throw new java.io.IOException("Conflict versions changed. Sync again to refresh conflicts.");
                    if (engine != null) engine.cancel();
                    File directory = new File(App.get().getNoBackupFilesDir(), "webdav/" + namespace(options, epoch));
                    char[] passphrase = options.passphrase.toCharArray();
                    try {
                        aggregate = new Aggregate(token, historySelected, history);
                        WebDavTransport transport = new WebDavTransport(options.url, options.username, options.password, options.encrypted);
                        transport.setRequestsAllowed(aggregate::allowed);
                        SyncReplicaStore replicas = new SyncReplicaStore(new File(App.get().getNoBackupFilesDir(), "sync"),
                                () -> WebDavCredentialStore.key("webhtv.sync.replica.v1"),
                                new File(App.get().getNoBackupFilesDir(), "lan-mesh-cache/objects"),
                                com.fongmi.android.tv.lanmesh.LanMeshScope::cacheAllowed);
                        engine = new WebDavEngine(directory, aggregate, transport, passphrase, WebDavSettings.deviceId(), replicas);
                    } finally { java.util.Arrays.fill(passphrase, '\0'); }
                    engineOptions = options;
                    engineEpoch = epoch;
                }
                current = engine;
                used = aggregate;
            }
            Aggregate active = used;
            result = rebuild ? current.rebuild(selected, save -> {
                synchronized (WebDavSyncManager.this) {
                    check(token);
                    active.guard();
                    save.run();
                }
            }) : current.run(selected, resolutions);
            if (!rebuild || !result.success) used.guard();
            if (result.success && result.conflicts.isEmpty() && result.warnings.isEmpty()) {
                try { WebDavSettings.markSuccess(options); }
                catch (Exception metadataFailure) {
                    if (!rebuild) throw metadataFailure;
                    WebDavRunResult committed = new WebDavRunResult(true, result.uploaded, result.downloaded, result.deleted,
                            result.conflicts, result.warnings, "recovery_metadata");
                    result = result.transferCountsConfirmed ? committed.withTransfers(result.uploadedFiles, result.downloadedFiles) : committed;
                }
            }
        } catch (Exception failure) {
            result = failure(failure);
        }
        Aggregate completed = used;
        if (completed != null) {
            try { completed.files.finish(result.success && completed.allowed()); }
            finally { completed.files.close(); }
        }
        WebDavRunResult delivered = result;
        boolean committed = rebuild && delivered.success;
        main.post(() -> finish(token, callback, !committed && completed != null && !completed.allowed() ? interrupted() : delivered, committed));
    }
    private void finish(long token, Callback callback, WebDavRunResult result, boolean committed) {
        boolean current = token == generation && foreground && !Setting.isIncognito();
        running = false;
        pendingConflicts = current && !result.conflicts.isEmpty();
        if (current) for (String line : WebDavDiagnostic.localCaptureLogLines(result.warnings)) Log.w("WebDAV", line);
        if (callback != null) callback.onComplete(current || committed ? result : interrupted());
        if (pendingDirty.getAndSet(false)) schedule();
    }
    private void complete(Callback callback, WebDavRunResult result) {
        long token = generation;
        if (callback != null) main.post(() -> callback.onComplete(token == generation && foreground ? result : interrupted()));
    }
    private void check(long token) throws java.io.InterruptedIOException {
        if (token != generation || !foreground || Setting.isIncognito()) throw new java.io.InterruptedIOException("cancelled");
    }
    private static WebDavRunResult failure(String text) {
        return new WebDavRunResult(false, 0, 0, 0, Collections.emptyList(), Collections.emptyList(), text);
    }
    private static WebDavRunResult interrupted() {
        return WebDavRunResult.failed("cancelled", new WebDavDiagnostic(WebDavDiagnostic.Stage.UNKNOWN,
                WebDavDiagnostic.Reason.CANCELLED, 0, WebDavDiagnostic.Etag.NOT_CHECKED));
    }
    private static WebDavRunResult failure(Exception failure) {
        return WebDavRunResult.failed(WebDavRuntimePolicy.errorCode(failure), WebDavDiagnostic.from(failure));
    }
    private final class Aggregate implements WebDavAdapter {
        private final long token;
        private final boolean historySelected;
        private final long capturedHistoryEpoch;
        private boolean invalidated;
        private final WebDavDataAdapter data = new WebDavDataAdapter();
        private final WebDavFileAdapter files = new WebDavFileAdapter();
        Aggregate(long token, boolean historySelected, long capturedHistoryEpoch) {
            this.token = token;
            this.historySelected = historySelected;
            this.capturedHistoryEpoch = capturedHistoryEpoch;
            data.setApplyAllowed(this::allowed);
            files.setApplyAllowed(this::allowed);
        }
        private synchronized boolean allowed() {
            if (generation != token || !foreground || Setting.isIncognito()
                    || historySelected && (historyEpoch.get() != capturedHistoryEpoch || !ViewingRecordSyncStore.isEnabled())) invalidated = true;
            return !invalidated;
        }
        private void guard() throws java.io.InterruptedIOException {
            if (!allowed()) throw new java.io.InterruptedIOException("cancelled");
        }
        @Override public WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception {
            guard();
            Set<WebDavModule> effective = EnumSet.noneOf(WebDavModule.class);
            effective.addAll(modules);
            if (!ViewingRecordSyncStore.isEnabled()) effective.remove(WebDavModule.HISTORY);
            WebDavSnapshot first = data.capture(effective);
            guard();
            WebDavSnapshot second = files.capture(effective);
            Map<String, WebDavItem> items = new LinkedHashMap<>(first.items);
            for (Map.Entry<String, WebDavItem> entry : second.items.entrySet())
                if (items.put(entry.getKey(), entry.getValue()) != null) throw new IllegalStateException("Duplicate adapter ownership");
            Set<WebDavModule> complete = EnumSet.noneOf(WebDavModule.class);
            complete.addAll(first.completeModules); complete.retainAll(second.completeModules);
            List<String> warnings = new ArrayList<>(first.warnings); warnings.addAll(second.warnings);
            Set<String> bindings = new HashSet<>(first.activeBindings); bindings.addAll(second.activeBindings);
            Set<String> partialHistory = second.completeModules.contains(WebDavModule.HISTORY) ? first.partialHistory : Collections.emptySet();
            return new WebDavSnapshot(items, complete, warnings, bindings, partialHistory, second.absentImplicitRoots);
        }
        @Override public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions(WebDavSnapshot expected) throws Exception {
            guard(); return data.historyDeletions(expected);
        }
        @Override public boolean mergeHistoryDeletions(Map<String, WebDavJsonMaster.HistoryDeletion> events, WebDavSnapshot expected) throws Exception {
            guard(); return data.mergeHistoryDeletions(events, expected);
        }
        @Override public boolean historyDeleted(WebDavItem item, Map<String, WebDavJsonMaster.HistoryDeletion> events) throws Exception {
            guard(); return data.historyDeleted(item, events);
        }
        @Override public WebDavApplyResult apply(Map<String, WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception {
            guard();
            Set<String> applied = new HashSet<>();
            List<String> warnings = new ArrayList<>();
            for (WebDavAdapter adapter : new WebDavAdapter[]{data, files}) {
                guard();
                Map<String, WebDavItem> owned = new LinkedHashMap<>();
                Set<String> removed = new HashSet<>();
                for (Map.Entry<String, WebDavItem> entry : upserts.entrySet()) {
                    if (ownedByFiles(entry.getKey()) != (adapter == files)) continue;
                    if (entry.getValue().module == WebDavModule.HISTORY && !ViewingRecordSyncStore.isEnabled()) continue;
                    owned.put(entry.getKey(), entry.getValue());
                }
                for (String key : deletes) {
                    if (ownedByFiles(key) != (adapter == files)) continue;
                    WebDavItem item = expected.items.get(key);
                    if (item != null && item.module == WebDavModule.HISTORY && !ViewingRecordSyncStore.isEnabled()) continue;
                    removed.add(key);
                }
                WebDavApplyResult result = adapter.apply(owned, removed, expected);
                applied.addAll(result.applied); warnings.addAll(result.warnings);
            }
            return new WebDavApplyResult(applied, warnings);
        }
        private boolean ownedByFiles(String key) { return key.startsWith("file/") || key.startsWith("secret/gitToken/"); }
    }
}
