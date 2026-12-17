package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.SyncCoordinator;
import com.fongmi.android.tv.webdav.SyncMergeKernel;
import com.fongmi.android.tv.webdav.SyncReplicaStore;
import com.fongmi.android.tv.webdav.WebDavAdapter;
import com.fongmi.android.tv.webdav.WebDavApplyResult;
import com.fongmi.android.tv.webdav.WebDavItem;
import com.fongmi.android.tv.webdav.WebDavJsonMaster;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;
import com.fongmi.android.tv.webdav.WebDavSnapshot;
import com.fongmi.android.tv.webdav.WebDavJournal.Baseline;
import com.fongmi.android.tv.webdav.WebDavProtocolState.Entry;
import com.fongmi.android.tv.webdav.WebDavProtocolState.Version;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

import static com.fongmi.android.tv.webdav.WebDavProtocolState.HASH_SIZE;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_ACTORS;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_CAPTURE;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_DATA;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_FILE;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_INLINE;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_INLINE_TOTAL;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_ITEMS;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_STAGED_DATA;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_VARIANTS;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.invalid;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.isId;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.join;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.newId;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.sameContent;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.validKey;
import static com.fongmi.android.tv.webdav.SyncMergeKernel.causalFrontier;

public final class LanMeshEngine implements AutoCloseable {
    private static final long MAX_CACHE_BYTES = 1024L * 1024 * 1024;
    private static final long DISK_RESERVE = 64L * 1024 * 1024;
    private static final int CHUNK_BYTES = 1024 * 1024;
    private static final int COPY_BUFFER = 64 * 1024;

    public interface Scope {
        boolean accepts(String key, WebDavModule module);
    }

    public interface Remote {
        LanMeshProtocol.Index index(Set<WebDavModule> selected) throws Exception;
        byte[] object(String key, String versionId, long offset, int limit) throws Exception;
    }

    public static final class SyncResult {
        public final boolean success;
        public final int received;
        public final int deleted;
        public final int files;
        public final long bytes;
        public final Set<WebDavModule> changedModules;
        public final List<String> warnings;

        SyncResult(boolean success, int received, int deleted, int files, long bytes,
                Set<WebDavModule> changedModules, List<String> warnings) {
            this.success = success; this.received = received; this.deleted = deleted; this.files = files; this.bytes = bytes;
            EnumSet<WebDavModule> modules = EnumSet.noneOf(WebDavModule.class);
            if (changedModules != null) modules.addAll(changedModules);
            this.changedModules = Collections.unmodifiableSet(modules);
            this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings == null ? Collections.emptyList() : warnings));
        }

        public boolean success() { return success; }
        public int received() { return received; }
        public int deleted() { return deleted; }
        public int files() { return files; }
        public long bytes() { return bytes; }
        public Set<WebDavModule> changedModules() { return changedModules; }
        public List<String> warnings() { return warnings; }
    }

    private static final class Local {
        final WebDavItem item;
        final byte[] hash;
        final long size;
        Local(WebDavItem item, byte[] hash, long size) { this.item=item; this.hash=hash; this.size=size; }
        boolean matches(Version version) {
            return version != null && !version.deleted() && version.file == (item.file != null)
                    && version.size == size && MessageDigest.isEqual(version.hash, hash);
        }
        String hashKey() { return hex(hash); }
    }

    private static final class Capture {
        final SyncReplicaStore.State state;
        final WebDavSnapshot snapshot;
        final Map<String, Local> local;
        final Map<String, WebDavJsonMaster.HistoryDeletion> history;
        final LanMeshProtocol.Index index;
        final List<String> warnings;
        Capture(SyncReplicaStore.State state, WebDavSnapshot snapshot, Map<String, Local> local,
                Map<String, WebDavJsonMaster.HistoryDeletion> history, LanMeshProtocol.Index index, List<String> warnings) {
            this.state=state; this.snapshot=snapshot; this.local=local; this.history=history; this.index=index; this.warnings=warnings;
        }
    }

    private static final class Planned {
        final String key;
        final WebDavModule module;
        final List<Version> versions;
        final Version winner;
        Planned(String key, WebDavModule module, List<Version> versions, Version winner) {
            this.key=key; this.module=module; this.versions=versions; this.winner=winner;
        }
    }

    private static final class CacheStamp {
        final long size;
        final long modifiedAt;
        CacheStamp(long size, long modifiedAt) { this.size=size; this.modifiedAt=modifiedAt; }
    }

    private static final Map<String, CacheStamp> VERIFIED_OBJECTS = new ConcurrentHashMap<>();

    private final File workDir;
    private final File objectsDir;
    private final SyncReplicaStore replicas;
    private final WebDavAdapter adapter;
    private final String initialActorId;
    private final BooleanSupplier allowed;
    private volatile boolean closed;

    public LanMeshEngine(File workDir, SyncReplicaStore replicas, WebDavAdapter adapter, String initialActorId, BooleanSupplier allowed) {
        this.workDir = Objects.requireNonNull(workDir);
        this.replicas = Objects.requireNonNull(replicas);
        this.adapter = Objects.requireNonNull(adapter);
        this.initialActorId = Objects.requireNonNull(initialActorId);
        this.allowed = Objects.requireNonNull(allowed);
        this.objectsDir = new File(workDir, "objects");
        if (!isId(initialActorId)) throw new IllegalArgumentException("Invalid LAN mesh actor identity");
    }

    private boolean accepts(String key, WebDavModule module) {
        return !(adapter instanceof Scope) || ((Scope) adapter).accepts(key, module);
    }

    public LanMeshProtocol.Index snapshot(Set<WebDavModule> selected) throws Exception {
        check();
        final EnumSet<WebDavModule> modules = copyModules(selected);
        return SyncCoordinator.exclusive(replicas.directory(), () -> captureAndPersist(modules).index);
    }

    public byte[] object(String key, String versionId, long offset, int limit) throws Exception {
        check();
        if (!validKey(key) || !isId(versionId) || offset < 0 || limit <= 0 || limit > CHUNK_BYTES) throw invalid();
        return SyncCoordinator.exclusive(replicas.directory(), () -> {
            check();
            SyncReplicaStore.State state = replicas.load(initialActorId, this::check);
            List<Version> versions = state.frontiers.get(key);
            Baseline baseline = state.baselines.get(key);
            if (versions == null || baseline == null || !WebDavModule.canonical(key, baseline.module)
                    || !WebDavModule.enables(key, baseline.module, state.complete)) throw invalid();
            if (!accepts(key, baseline.module)) throw invalid();
            Version requested = null;
            for (Version version : versions) if (version.id.equals(versionId)) { requested = version; break; }
            if (requested == null || requested.deleted()) throw invalid();
            if (requested.size < 0 || requested.size > (requested.file ? MAX_FILE : MAX_DATA) || offset > requested.size) throw invalid();
            File source = objectFile(requested.hash);
            if (!cacheValid(source, requested.hash, requested.size, new HashMap<>())) throw new IOException("LAN payload is unavailable or changed");
            long stableSize = source.length();
            long stableModifiedAt = source.lastModified();
            long remaining = requested.size - offset;
            int length = (int) Math.min((long) limit, remaining);
            byte[] result = new byte[length];
            try (RandomAccessFile file = new RandomAccessFile(source, "r")) {
                file.seek(offset);
                file.readFully(result);
            }
            if (!source.isFile() || source.length() != stableSize || source.lastModified() != stableModifiedAt) {
                VERIFIED_OBJECTS.remove(source.getCanonicalPath());
                throw new IOException("LAN payload changed during read");
            }
            return result;
        });
    }

    public SyncResult sync(Remote remote, Set<WebDavModule> selected) {
        EnumSet<WebDavModule> modules;
        try { modules = copyModules(selected); }
        catch (Exception invalidSelection) { return failure("LAN sync selection is invalid"); }
        try {
            check();
            Objects.requireNonNull(remote);
            return SyncCoordinator.exclusive(replicas.directory(), () -> syncLocked(remote, modules));
        } catch (Exception error) {
            return failure("LAN sync stopped before replica acknowledgement (" + error.getClass().getSimpleName() + ")");
        }
    }

    private SyncResult syncLocked(Remote remote, EnumSet<WebDavModule> selected) throws Exception {
        check();
        LinkedHashSet<String> warnings = new LinkedHashSet<>();
        EnumSet<WebDavModule> changedModules = EnumSet.noneOf(WebDavModule.class);
        int receivedCount = 0, deletedCount = 0;
        Capture local = captureAndPersist(selected);
        warnings.addAll(local.warnings);
        check();
        LanMeshProtocol.Index suppliedIndex = remote.index(local.index.modules());
        if (suppliedIndex == null) throw invalid();
        LanMeshProtocol.Index remoteIndex = LanMeshProtocol.decode(LanMeshProtocol.encode(suppliedIndex));
        check();
        Map<String, Entry> remoteEntries = remoteIndex.entries();
        for (Map.Entry<String, Entry> row : remoteEntries.entrySet())
            if (!accepts(row.getKey(), WebDavModule.syncOwner(row.getKey(), row.getValue().module))) throw invalid();
        if (local.index.actorId().equals(remoteIndex.actorId())) return result(warnings, 0, 0, 0, 0, changedModules);

        EnumSet<WebDavModule> common = copyModules(local.index.modules());
        common.retainAll(remoteIndex.modules());
        Map<String, WebDavJsonMaster.HistoryDeletion> mergedHistory = Collections.emptyMap();
        if (common.contains(WebDavModule.HISTORY)) {
            mergedHistory = SyncMergeKernel.mergeHistoryDeletions(local.history, remoteIndex.historyDeletes());
            if (!sameHistory(local.history, mergedHistory)) {
                ensureUnchanged(local, selected);
                check();
                final Map<String, WebDavJsonMaster.HistoryDeletion> toMerge = mergedHistory;
                final WebDavSnapshot historyExpected = local.snapshot;
                boolean merged = SyncCoordinator.applying(SyncCoordinator.CHANNEL_LAN_MESH,
                        () -> adapter.mergeHistoryDeletions(toMerge, historyExpected));
                check();
                if (!merged) {
                    common.remove(WebDavModule.HISTORY);
                    mergedHistory = Collections.emptyMap();
                    warnings.add("History deletion events were not applied; history was left unchanged");
                } else {
                    changedModules.add(WebDavModule.HISTORY);
                    local = captureAndPersist(selected);
                    warnings.addAll(local.warnings);
                    common.retainAll(local.index.modules());
                    common.retainAll(remoteIndex.modules());
                    if (!common.contains(WebDavModule.HISTORY)) mergedHistory = Collections.emptyMap();
                }
            }
        }

        Map<String, Version> remoteVersions = versionsById(remoteEntries);
        long transferredBytes = 0;
        Map<String, Planned> plan = Collections.emptyMap();
        Map<String, WebDavItem> upserts = new TreeMap<>();
        Set<String> deletes = new HashSet<>();
        Map<String, Local> localBefore = local.local;
        for (int aliasPass = 0; aliasPass < 2; aliasPass++) {
            Map<String, Entry> localEntries = local.index.entries();
            plan = mergeEntries(localEntries, remoteEntries, common);
            for (Map.Entry<String, Planned> entry : new ArrayList<>(plan.entrySet())) {
                Planned row = entry.getValue();
                Local here = local.local.get(row.key);
                Baseline baseline = local.state.baselines.get(row.key);
                boolean bindingChanged = here != null && baseline != null && !baseline.binding.equals(here.item.binding);
                if (row.winner.deleted() && here != null && !bindingChanged && adapter.keepReferencedSource(row.key, local.snapshot)) {
                    SortedMap<String, Long> clock = SyncMergeKernel.nextClock(row.versions, row.versions, local.state.actor);
                    Version kept = new Version(newId(), clock, newId(), here.hash, here.size,
                            Math.max(0, here.item.modifiedAt), here.item.file != null);
                    storeLocal(here);
                    plan.put(row.key, new Planned(row.key, row.module, new ArrayList<>(Collections.singletonList(kept)), kept));
                }
            }
            Map<String, List<Version>> mergedFrontiers = copyFrontiers(local.state.frontiers);
            for (Planned row : plan.values()) mergedFrontiers.put(row.key, row.versions);
            ensureReferenceBudget(mergedFrontiers);
            ensureDownloadBudget(plan);

            for (Planned row : plan.values()) {
                for (Version version : row.versions) {
                    check();
                    if (version.deleted()) continue;
                    File cached = objectFile(version.hash);
                    if (cacheValid(cached, version.hash, version.size, new HashMap<>())) continue;
                    if (version.inline != null) {
                        writeInline(version);
                        continue;
                    }
                    Version advertised = remoteVersions.get(version.id);
                    if (advertised == null || !sameContent(advertised, version)) throw new IOException("A live LAN version has no verified payload source");
                    transferredBytes += download(remote, row.key, version);
                }
            }

            ensureUnchanged(local, selected);
            upserts = new TreeMap<>();
            deletes = new HashSet<>();
            localBefore = local.local;
            for (Planned row : plan.values()) {
                Local here = localBefore.get(row.key);
                Baseline baseline = local.state.baselines.get(row.key);
                boolean bindingChanged = here != null && baseline != null && !baseline.binding.equals(here.item.binding);
                if (row.winner.deleted()) {
                    if (here != null && !bindingChanged) deletes.add(row.key);
                    else if (here != null) warnings.add(row.module.id() + ": source binding changed; delete was not applied");
                } else if (here == null || !here.matches(row.winner)) {
                    if (bindingChanged) {
                        warnings.add(row.module.id() + ": source binding changed; remote content was not applied");
                        continue;
                    }
                    byte[] data = row.winner.file ? null : readObjectBytes(row.winner);
                    File file = row.winner.file ? objectFile(row.winner.hash) : null;
                    String binding = here == null ? "" : here.item.binding;
                    WebDavItem item = data == null ? new WebDavItem(row.key, row.module, file, row.winner.modifiedAt, binding)
                            : new WebDavItem(row.key, row.module, data, row.winner.modifiedAt, binding);
                    upserts.put(row.key, item);
                }
            }
            if (aliasPass == 0 && !upserts.isEmpty() && adapter.prepareSourceAliases(upserts, local.snapshot)) {
                local = captureAndPersist(selected);
                warnings.addAll(local.warnings);
                common = copyModules(local.index.modules());
                common.retainAll(remoteIndex.modules());
                if (!common.contains(WebDavModule.HISTORY)) mergedHistory = Collections.emptyMap();
                continue;
            }
            break;
        }

        Set<String> requested = new HashSet<>(upserts.keySet());
        requested.addAll(deletes);
        Set<String> applied = Collections.emptySet();
        if (!requested.isEmpty()) {
            check();
            final WebDavSnapshot expectedSnapshot = local.snapshot;
            final Map<String, WebDavItem> applyUpserts = upserts;
            final Set<String> applyDeletes = deletes;
            WebDavApplyResult result = SyncCoordinator.applying(SyncCoordinator.CHANNEL_LAN_MESH,
                    () -> adapter.apply(applyUpserts, applyDeletes, expectedSnapshot));
            check();
            if (result == null || !requested.containsAll(result.applied)) throw invalid();
            applied = result.applied;
            warnings.addAll(result.warnings);
        }

        check();
        WebDavSnapshot afterSnapshot = adapter.capture(selected);
        Map<String, Local> after = inspect(afterSnapshot, selected);
        for (Planned row : plan.values()) {
            check();
            if (!WebDavModule.enables(row.key, row.module, afterSnapshot.completeModules)) {
                warnings.add(row.module.id() + ": module became incomplete before acknowledgement");
                continue;
            }
            Local before = localBefore.get(row.key);
            Local now = after.get(row.key);
            boolean requestedApply = requested.contains(row.key);
            boolean valid = !requestedApply || applied.contains(row.key);
            valid &= row.winner.deleted() ? now == null : now != null && now.matches(row.winner);
            if (before != null && now != null && !before.item.binding.equals(now.item.binding)) valid = false;
            Baseline previous = local.state.baselines.get(row.key);
            if (now == null && previous != null && !previous.version.deleted() && !previous.binding.isEmpty()
                    && !afterSnapshot.activeBindings.contains(previous.binding)) valid = false;
            if (!valid) {
                warnings.add(row.module.id() + ": local result was not verified; retry sync");
                continue;
            }
            SortedMap<String, Long> observedClock = join(row.versions);
            Version observed = new Version(row.winner.id, observedClock, row.winner.object, row.winner.hash,
                    row.winner.size, row.winner.modifiedAt, row.winner.file);
            String binding = now == null ? previous == null ? "" : previous.binding : now.item.binding;
            local.state.acknowledge(row.key, new Baseline(row.module, observed, binding), row.versions);
            if (requestedApply && applied.contains(row.key)) {
                changedModules.add(row.module);
                if (row.winner.deleted()) deletedCount++;
                else receivedCount++;
            }
        }

        for (WebDavModule module : selected) {
            if (afterSnapshot.completeModules.contains(module)) local.state.complete.add(module);
        }
        if (common.contains(WebDavModule.HISTORY) && afterSnapshot.completeModules.contains(WebDavModule.HISTORY))
            local.state.history(mergedHistory.isEmpty() ? local.history : mergedHistory);
        replicas.save(local.state, this::check);
        cleanupCache(local.state);
        warnings.addAll(afterSnapshot.warnings);
        return result(warnings, receivedCount, deletedCount, appliedFileCount(upserts, applied), transferredBytes, changedModules);
    }

    private Capture captureAndPersist(Set<WebDavModule> selected) throws Exception {
        check();
        SyncReplicaStore.State state = replicas.load(initialActorId, this::check);
        EnumSet<WebDavModule> previouslyComplete = copyModules(state.complete);
        WebDavSnapshot snapshot = adapter.capture(selected);
        check();
        Map<String, Local> local = inspect(snapshot, selected);
        EnumSet<WebDavModule> complete = copyModules(snapshot.completeModules);
        complete.retainAll(selected);
        List<String> warnings = new ArrayList<>(snapshot.warnings);
        if (!complete.containsAll(selected)) warnings.add("Some selected modules were incomplete and were left unchanged");
        EnumSet<WebDavModule> rebaselineModules = EnumSet.noneOf(WebDavModule.class);
        Map<String, List<Version>> updated = copyFrontiers(state.frontiers);
        Set<String> keys = new java.util.TreeSet<>(local.keySet());
        keys.addAll(state.baselines.keySet());
        Map<String, Local> toCache = new TreeMap<>();
        for (String key : keys) {
            check();
            Local here = local.get(key);
            Baseline base = state.baselines.get(key);
            WebDavModule module = here != null ? WebDavModule.syncOwner(key, here.item.module)
                    : base == null ? null : WebDavModule.syncOwner(key, base.module);
            if (module == null || !WebDavModule.enables(key, module, complete) || !accepts(key, module)) continue;
            if (base != null && WebDavModule.syncOwner(key, base.module) != module) throw invalid();
            List<Version> frontier = updated.get(key);
            if (frontier == null) frontier = new ArrayList<>();
            else frontier = new ArrayList<>(causalFrontier(frontier));
            if (base != null && frontier.isEmpty()) throw invalid();

            if (here != null) {
                boolean represented = represented(here, frontier);
                if (!represented && (base == null || !here.matches(base.version))) {
                    SortedMap<String, Long> clock = SyncMergeKernel.nextClock(frontier, frontier, state.actor);
                    Version operation = new Version(newId(), clock, newId(), here.hash, here.size,
                            Math.max(0, here.item.modifiedAt), here.item.file != null);
                    frontier = causalFrontier(append(frontier, operation));
                }
                toCache.put(key, here);
            } else if (base != null && !base.version.deleted()
                    && complete.stream().anyMatch(m -> WebDavModule.enables(key, module, Collections.singleton(m)))
                    && !previouslyComplete.stream().anyMatch(m -> WebDavModule.enables(key, module, Collections.singleton(m)))) {
                for (WebDavModule selectedModule : complete)
                    if (WebDavModule.enables(key, module, Collections.singleton(selectedModule))) rebaselineModules.add(selectedModule);
            } else if (base != null && !base.version.deleted()
                    && !base.binding.isEmpty() && previouslyComplete.stream().anyMatch(m -> WebDavModule.enables(key, module, Collections.singleton(m)))
                    && complete.stream().anyMatch(m -> WebDavModule.enables(key, module, Collections.singleton(m)))
                    && snapshot.activeBindings.contains(base.binding)) {
                SortedMap<String, Long> clock = SyncMergeKernel.nextClock(frontier, frontier, state.actor);
                Version tombstone = new Version(newId(), clock, null, null, 0, System.currentTimeMillis(), false);
                frontier = causalFrontier(append(frontier, tombstone));
            }
            updated.put(key, frontier);
        }

        ensureReferenceBudget(updated);
        ensureLocalWriteBudget(toCache);
        for (Local item : toCache.values()) storeLocal(item);

        for (String key : keys) {
            Local here = local.get(key);
            Baseline previous = state.baselines.get(key);
            WebDavModule module = here != null ? WebDavModule.syncOwner(key, here.item.module) : previous == null ? null : WebDavModule.syncOwner(key, previous.module);
            if (module == null || !WebDavModule.enables(key, module, complete) || !accepts(key, module)) continue;
            List<Version> frontier = updated.get(key);
            if (frontier == null || frontier.isEmpty()) continue;
            Version winner = Collections.max(frontier, SyncMergeKernel::compareVersions);
            if (module.recordLike() && frontier.size() > 1) {
                winner = winner.withClock(join(frontier));
                frontier = Collections.singletonList(winner);
                updated.put(key, frontier);
            }
            if (here != null ? !here.matches(winner) : !winner.deleted()) continue;
            SortedMap<String, Long> observedClock = join(frontier);
            Version observed = new Version(winner.id, observedClock, winner.object, winner.hash, winner.size, winner.modifiedAt, winner.file);
            String binding = here != null ? here.item.binding : previous == null ? "" : previous.binding;
            state.acknowledge(key, new Baseline(module, observed, binding), frontier);
        }

        for (WebDavModule module : selected) {
            if (complete.contains(module) && !rebaselineModules.contains(module)) state.complete.add(module);
            else state.complete.remove(module);
        }
        Map<String, WebDavJsonMaster.HistoryDeletion> history = Collections.emptyMap();
        if (complete.contains(WebDavModule.HISTORY)) {
            history = adapter.historyDeletions(snapshot);
            if (history == null) throw invalid();
            SyncMergeKernel.mergeHistoryDeletions(Collections.emptyMap(), history);
            state.history(history);
        }
        replicas.save(state, this::check);
        cleanupCache(state);
        EnumSet<WebDavModule> publishable = copyModules(complete);
        publishable.retainAll(state.complete);
        for (WebDavModule module : complete) if (!publishable.contains(module))
            warnings.add(module.id() + ": source continuity has a gap; module withheld until values are reconciled");
        LanMeshProtocol.Index index = buildIndex(state, publishable, history, warnings);
        return new Capture(state, snapshot, local, history, index, warnings);
    }

    private LanMeshProtocol.Index buildIndex(SyncReplicaStore.State state, Set<WebDavModule> complete,
            Map<String, WebDavJsonMaster.HistoryDeletion> history, List<String> warnings) throws Exception {
        EnumSet<WebDavModule> included = copyModules(complete);
        Map<String, Boolean> verified = new HashMap<>();
        for (Map.Entry<String, Baseline> row : state.baselines.entrySet()) {
            if (!WebDavModule.enables(row.getKey(), row.getValue().module, included) || !accepts(row.getKey(), row.getValue().module)) continue;
            List<Version> versions = state.frontiers.get(row.getKey());
            if (versions == null || versions.isEmpty()) throw invalid();
            for (Version version : versions) if (!version.deleted()
                    && !cacheValid(objectFile(version.hash), version.hash, version.size, verified)) {
                included.remove(row.getValue().module);
                for (WebDavModule module : new ArrayList<>(included))
                    if (WebDavModule.enables(row.getKey(), row.getValue().module, Collections.singleton(module))) included.remove(module);
                warnings.add(row.getValue().module.id() + ": verified content unavailable; module withheld");
                break;
            }
        }
        Map<String, Entry> entries = new TreeMap<>();
        long inlineTotal = 0;
        for (Map.Entry<String, Baseline> row : state.baselines.entrySet()) {
            Baseline baseline = row.getValue();
            if (!WebDavModule.enables(row.getKey(), baseline.module, included) || !accepts(row.getKey(), baseline.module)) continue;
            List<Version> stored = state.frontiers.get(row.getKey());
            if (stored == null || stored.isEmpty()) throw invalid();
            List<Version> versions = new ArrayList<>(stored);
            versions.sort(Comparator.comparing(v -> v.id));
            List<Version> portable = new ArrayList<>(versions.size());
            for (Version version : versions) {
                if (version.deleted()) {
                    portable.add(version);
                    continue;
                }
                String objectId = LanMeshProtocol.portableObjectId(row.getKey(), baseline.module, version);
                if (version.file || version.size > MAX_INLINE || inlineTotal + version.size > MAX_INLINE_TOTAL) {
                    portable.add(new Version(version.id, version.clock, objectId, version.hash, version.size, version.modifiedAt, version.file));
                    continue;
                }
                byte[] body = readObjectBytes(version);
                inlineTotal += body.length;
                portable.add(new Version(version.id, version.clock, objectId, version.hash, version.size,
                        version.modifiedAt, false, body));
            }
            entries.put(row.getKey(), new Entry(baseline.module, portable));
        }
        Map<String, WebDavJsonMaster.HistoryDeletion> deletions = included.contains(WebDavModule.HISTORY)
                ? new TreeMap<>(history) : Collections.emptyMap();
        LanMeshProtocol.Index index = new LanMeshProtocol.Index(state.actor, state.localSeq, included, entries, deletions);
        LanMeshProtocol.encode(index);
        return index;
    }

    private void ensureDownloadBudget(Map<String, Planned> plan) throws Exception {
        ensureObjectsDirectory();
        Map<String, Long> refs = new TreeMap<>();
        for (Planned row : plan.values()) for (Version version : row.versions) if (!version.deleted()) {
            String hash = hex(version.hash);
            Long previous = refs.putIfAbsent(hash, version.size);
            if (previous != null && previous != version.size) throw invalid();
        }
        long referenceBytes = sum(refs.values());
        if (referenceBytes > MAX_CACHE_BYTES) throw new IOException("LAN current object references exceed disk limit");
        long physical = cachePhysicalBytes();
        long missing = 0;
        Map<String, Boolean> valid = new HashMap<>();
        for (Map.Entry<String, Long> row : refs.entrySet()) {
            byte[] hash = unhex(row.getKey());
            if (cacheValid(objectFile(hash), hash, row.getValue(), valid)) continue;
            File part = partFile(hash);
            long offset = 0;
            if (part.exists()) {
                if (!part.isFile() || part.length() > row.getValue()) throw invalid();
                offset = part.length();
            }
            missing = safeAdd(missing, row.getValue() - offset);
        }
        if (physical > MAX_CACHE_BYTES || missing > MAX_CACHE_BYTES - physical) throw new IOException("LAN payload cache exceeds disk limit");
        if (missing > 0 && workDir.getUsableSpace() < safeAdd(missing, DISK_RESERVE)) throw new IOException("Insufficient disk space for LAN payloads");
    }

    private long download(Remote remote, String key, Version version) throws Exception {
        File part = partFile(version.hash);
        File object = objectFile(version.hash);
        ensureObjectsDirectory();
        if (part.exists() && (!part.isFile() || part.length() > version.size)) delete(part);
        if (!part.exists()) { check(); try (FileOutputStream ignored = new FileOutputStream(part)) { } }
        long offset = part.length();
        long transferred = 0;
        while (offset < version.size) {
            check();
            int requested = (int) Math.min((long) CHUNK_BYTES, version.size - offset);
            byte[] chunk = remote.object(key, version.id, offset, requested);
            if (chunk == null || chunk.length != requested || chunk.length > CHUNK_BYTES) throw new IOException("Peer returned a short or oversized LAN range");
            check();
            try (FileOutputStream out = new FileOutputStream(part, true)) {
                out.write(chunk);
                out.getFD().sync();
            }
            transferred = safeAdd(transferred, chunk.length);
            offset = safeAdd(offset, chunk.length);
        }
        if (part.length() != version.size || !MessageDigest.isEqual(digestFile(part), version.hash)) {
            delete(part);
            throw new IOException("Peer payload hash did not match its LAN index");
        }
        check();
        if (object.exists() && !object.delete()) throw new IOException("Cannot replace LAN payload cache object");
        check();
        if (!SyncCoordinator.replaceFile(part, object)) throw new IOException("Cannot commit verified LAN payload");
        rememberCache(object, version.hash, version.size);
        return transferred;
    }

    private void writeInline(Version version) throws Exception {
        if (version.inline == null || version.inline.length != version.size
                || !MessageDigest.isEqual(digest(version.inline), version.hash)) throw invalid();
        File part = partFile(version.hash);
        File object = objectFile(version.hash);
        ensureObjectsDirectory();
        check();
        try (FileOutputStream out = new FileOutputStream(part)) { out.write(version.inline); out.getFD().sync(); }
        if (object.exists()) delete(object);
        check();
        if (!SyncCoordinator.replaceFile(part, object)) throw new IOException("Cannot commit inline LAN payload");
        rememberCache(object, version.hash, version.size);
    }

    private void storeLocal(Local local) throws Exception {
        File target = objectFile(local.hash);
        if (cacheValid(target, local.hash, local.size, new HashMap<>())) return;
        ensureObjectsDirectory();
        File temporary = File.createTempFile("lanmesh-", ".tmp", objectsDir);
        MessageDigest digest = sha256();
        long copied = 0;
        try {
            InputStream input = local.item.file == null ? new ByteArrayInputStream(local.item.data)
                    : new BufferedInputStream(new FileInputStream(local.item.file));
            try (InputStream in = input; FileOutputStream file = new FileOutputStream(temporary);
                 java.security.DigestOutputStream out = new java.security.DigestOutputStream(new BufferedOutputStream(file), digest)) {
                byte[] buffer = new byte[COPY_BUFFER]; int n;
                while ((n = in.read(buffer)) != -1) {
                    check();
                    if (n == 0 || (copied = safeAdd(copied, n)) > local.size) throw new IOException("Local payload changed during LAN capture");
                    out.write(buffer, 0, n);
                }
                out.flush(); file.getFD().sync();
            }
            if (copied != local.size || !MessageDigest.isEqual(digest.digest(), local.hash)) throw new IOException("Local payload changed during LAN capture");
            check();
            if (target.exists() && !target.delete()) throw new IOException("Cannot replace LAN payload cache object");
            check();
            if (!SyncCoordinator.replaceFile(temporary, target)) throw new IOException("Cannot commit local LAN payload");
            rememberCache(target, local.hash, local.size);
        } finally {
            if (temporary.exists()) try { check(); temporary.delete(); } catch (Exception ignored) { }
        }
    }

    private void ensureUnchanged(Capture expected, Set<WebDavModule> selected) throws Exception {
        check();
        WebDavSnapshot current = adapter.capture(selected);
        Map<String, Local> observed = inspect(current, selected);
        if (!sameSnapshot(expected.snapshot, expected.local, current, observed))
            throw new IOException("Local source changed during LAN sync; no remote apply was acknowledged");
    }

    private static boolean sameSnapshot(WebDavSnapshot first, Map<String, Local> a, WebDavSnapshot second, Map<String, Local> b) {
        if (!first.completeModules.equals(second.completeModules) || !first.activeBindings.equals(second.activeBindings)
                || !first.partialHistory.equals(second.partialHistory) || !first.absentImplicitRoots.equals(second.absentImplicitRoots)
                || !a.keySet().equals(b.keySet())) return false;
        for (String key : a.keySet()) {
            Local x = a.get(key), y = b.get(key);
            if (x.item.module != y.item.module || x.item.modifiedAt != y.item.modifiedAt
                    || !x.item.binding.equals(y.item.binding) || x.size != y.size || !Arrays.equals(x.hash, y.hash)) return false;
        }
        return true;
    }

    private Map<String, Local> inspect(WebDavSnapshot snapshot, Set<WebDavModule> selected) throws Exception {
        if (snapshot == null || !selected.containsAll(snapshot.completeModules)) throw invalid();
        if (snapshot.items.size() > MAX_ITEMS || snapshot.activeBindings.size() > MAX_ITEMS) throw invalid();
        for (String binding : snapshot.activeBindings) if (binding == null || binding.isEmpty() || binding.length() > 4096) throw invalid();
        Map<String, Local> result = new TreeMap<>();
        long total = 0, dataTotal = 0;
        for (Map.Entry<String, WebDavItem> row : snapshot.items.entrySet()) {
            check();
            WebDavItem item = row.getValue();
            if (item == null || !validKey(item.key) || !item.key.equals(row.getKey())
                    || !WebDavModule.enables(item.key, item.module, selected) || item.binding.length() > 4096
                    || (item.data == null) == (item.file == null)) throw invalid();
            if (!WebDavModule.enables(item.key, item.module, snapshot.completeModules) || !accepts(item.key, item.module)) continue;
            long size = item.file == null ? item.data.length : item.file.length();
            long max = item.file == null ? MAX_DATA : MAX_FILE;
            total = safeAdd(total, size);
            if (size < 0 || size > max || total > MAX_CAPTURE) throw new IOException("Local LAN capture exceeds payload limit");
            if (item.data != null) {
                dataTotal = safeAdd(dataTotal, size);
                if (dataTotal > MAX_STAGED_DATA) throw new IOException("Local LAN capture exceeds staged memory limit");
            } else if (!item.file.isFile()) throw new IOException("Local LAN file disappeared during capture");
            byte[] hash = item.data == null ? digestFile(item.file) : digest(item.data);
            if (item.file != null && (item.file.length() != size || !item.file.isFile())) throw new IOException("Local LAN file changed during capture");
            result.put(item.key, new Local(item, hash, size));
        }
        return result;
    }

    private static Map<String, Planned> mergeEntries(Map<String, Entry> local, Map<String, Entry> remote, Set<WebDavModule> common) throws Exception {
        Set<String> keys = new java.util.TreeSet<>();
        keys.addAll(local.keySet()); keys.addAll(remote.keySet());
        Map<String, Planned> plan = new TreeMap<>();
        Map<String, String> versionOwners = new HashMap<>();
        for (String key : keys) {
            Entry left = local.get(key), right = remote.get(key);
            WebDavModule leftModule = left == null ? null : WebDavModule.syncOwner(key, left.module);
            WebDavModule rightModule = right == null ? null : WebDavModule.syncOwner(key, right.module);
            WebDavModule module = leftModule != null ? leftModule : rightModule;
            if (!WebDavModule.enables(key, module, common)) continue;
            if (leftModule != null && rightModule != null && leftModule != rightModule) throw invalid();
            List<Version> versions = new ArrayList<>();
            if (left != null) versions.addAll(left.versions);
            if (right != null) for (Version version : right.versions) versions = SyncMergeKernel.merge(versions, version);
            for (Version version : versions) {
                String owner = versionOwners.putIfAbsent(version.id, key);
                if (owner != null && !owner.equals(key)) throw invalid();
            }
            versions = new ArrayList<>(causalFrontier(versions));
            if (versions.isEmpty() || versions.size() > MAX_VARIANTS) throw invalid();
            Version winner = Collections.max(versions, SyncMergeKernel::compareVersions);
            if (module.recordLike() && versions.size() > 1) {
                winner = winner.withClock(join(versions));
                versions = new ArrayList<>(Collections.singletonList(winner));
            }
            plan.put(key, new Planned(key, module, versions, winner));
        }
        return plan;
    }

    private byte[] readObjectBytes(Version version) throws Exception {
        if (version.file || version.size > MAX_DATA || version.size > Integer.MAX_VALUE) throw invalid();
        File file = objectFile(version.hash);
        if (!cacheValid(file, version.hash, version.size, new HashMap<>())) throw invalid();
        byte[] data = new byte[(int) version.size];
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            int offset = 0, n;
            while (offset < data.length && (n = in.read(data, offset, data.length - offset)) != -1) {
                check(); if (n == 0) throw invalid(); offset += n;
            }
            if (offset != data.length || in.read() != -1) throw invalid();
        }
        if (!MessageDigest.isEqual(digest(data), version.hash)) throw invalid();
        return data;
    }

    private void ensureLocalWriteBudget(Map<String, Local> local) throws Exception {
        ensureObjectsDirectory();
        Map<String, Local> missing = new TreeMap<>();
        for (Local item : local.values()) if (!cacheValid(objectFile(item.hash), item.hash, item.size, new HashMap<>())) missing.put(item.hashKey(), item);
        long extra = 0;
        for (Local item : missing.values()) extra = safeAdd(extra, item.size);
        long physical = cachePhysicalBytes();
        if (physical > MAX_CACHE_BYTES || extra > MAX_CACHE_BYTES - physical) throw new IOException("LAN payload cache exceeds disk limit");
        if (extra > 0 && workDir.getUsableSpace() < safeAdd(extra, DISK_RESERVE)) throw new IOException("Insufficient disk space for local LAN payloads");
    }

    private void ensureReferenceBudget(Map<String, List<Version>> frontiers) throws IOException {
        Map<String, Long> refs = new HashMap<>();
        for (List<Version> versions : frontiers.values()) for (Version version : versions) if (!version.deleted()) {
            String hash = hex(version.hash);
            Long prior = refs.putIfAbsent(hash, version.size);
            if (prior != null && prior.longValue() != version.size) throw invalid();
        }
        if (sum(refs.values()) > MAX_CACHE_BYTES) throw new IOException("LAN current object references exceed disk limit");
    }

    private boolean cacheValid(File file, byte[] expectedHash, long expectedSize, Map<String, Boolean> verified) throws Exception {
        if (expectedHash == null || expectedHash.length != HASH_SIZE
                || !file.getName().equals(hex(expectedHash) + ".obj")) return false;
        String key = file.getCanonicalPath();
        if (!file.isFile() || file.length() != expectedSize) {
            verified.put(key, false);
            VERIFIED_OBJECTS.remove(key);
            return false;
        }
        long modifiedAt = file.lastModified();
        CacheStamp stamp = VERIFIED_OBJECTS.get(key);
        if (stamp != null && stamp.size == expectedSize && stamp.modifiedAt == modifiedAt) {
            verified.put(key, true);
            return true;
        }
        Boolean prior = verified.get(key);
        if (Boolean.FALSE.equals(prior)) return false;
        boolean valid = MessageDigest.isEqual(digestFile(file), expectedHash);
        if (valid && file.length() == expectedSize && file.lastModified() == modifiedAt) {
            VERIFIED_OBJECTS.put(key, new CacheStamp(expectedSize, modifiedAt));
        } else {
            valid = false;
            VERIFIED_OBJECTS.remove(key);
        }
        verified.put(key, valid);
        return valid;
    }

    private static void rememberCache(File file, byte[] hash, long size) throws IOException {
        if (hash == null || hash.length != HASH_SIZE || !file.getName().equals(hex(hash) + ".obj") || file.length() != size) throw invalid();
        VERIFIED_OBJECTS.put(file.getCanonicalPath(), new CacheStamp(size, file.lastModified()));
    }

    private byte[] digestFile(File file) throws Exception {
        MessageDigest digest = sha256();
        long count = 0;
        try (InputStream in = new BufferedInputStream(new DigestInputStream(new FileInputStream(file), digest))) {
            byte[] buffer = new byte[COPY_BUFFER]; int n;
            while ((n = in.read(buffer)) != -1) { check(); count = safeAdd(count, n); }
        }
        if (count != file.length()) throw new IOException("LAN cache file changed during verification");
        return digest.digest();
    }

    private byte[] digest(byte[] bytes) throws IOException { return sha256().digest(bytes); }
    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (Exception impossible) { throw new IOException(impossible); }
    }

    private void ensureObjectsDirectory() throws IOException {
        check();
        if (!objectsDir.isDirectory() && !objectsDir.mkdirs() && !objectsDir.isDirectory()) throw new IOException("Cannot create private LAN payload cache");
    }

    private File objectFile(byte[] hash) throws IOException { return cacheFile(hash, ".obj"); }
    private File partFile(byte[] hash) throws IOException { return cacheFile(hash, ".part"); }
    private File cacheFile(byte[] hash, String suffix) throws IOException {
        if (hash == null || hash.length != HASH_SIZE) throw invalid();
        String name = hex(hash) + suffix;
        File file = new File(objectsDir, name);
        if (!file.getParentFile().getCanonicalFile().equals(objectsDir.getCanonicalFile())) throw invalid();
        return file;
    }

    private long cachePhysicalBytes() throws IOException {
        if (!objectsDir.exists()) return 0;
        File[] files = objectsDir.listFiles();
        if (files == null) throw new IOException("Cannot inspect private LAN payload cache");
        long total = 0;
        for (File file : files) if (file.isFile()) total = safeAdd(total, file.length());
        return total;
    }

    private void cleanupCache(SyncReplicaStore.State state) throws IOException {
        if (!objectsDir.exists()) return;
        Set<String> live = new HashSet<>();
        for (List<Version> versions : state.frontiers.values()) for (Version version : versions) if (!version.deleted()) live.add(hex(version.hash) + ".obj");
        File[] files = objectsDir.listFiles();
        if (files == null) throw new IOException("Cannot inspect private LAN payload cache");
        for (File file : files) {
            String name = file.getName();
            if (!file.isFile()) continue;
            boolean keepObject = name.matches("[0-9a-f]{64}\\.obj") && live.contains(name);
            boolean keepPart = name.matches("[0-9a-f]{64}\\.part") && file.length() <= MAX_FILE;
            if (!keepObject && !keepPart) {
                VERIFIED_OBJECTS.remove(file.getCanonicalPath());
                delete(file);
            }
        }
        if (cachePhysicalBytes() > MAX_CACHE_BYTES) throw new IOException("LAN payload cache exceeds disk limit");
    }

    private void delete(File file) throws IOException {
        check();
        if (file.exists() && !file.delete()) throw new IOException("Cannot remove private LAN cache file");
    }

    private static Map<String, Version> versionsById(Map<String, Entry> entries) throws IOException {
        Map<String, Version> result = new HashMap<>();
        for (Entry entry : entries.values()) for (Version version : entry.versions)
            if (result.put(version.id, version) != null) throw invalid();
        return result;
    }

    private static boolean represented(Local local, List<Version> versions) {
        for (Version version : versions) if (local.matches(version) && local.item.modifiedAt <= version.modifiedAt) return true;
        return false;
    }

    private static List<Version> append(List<Version> values, Version item) {
        List<Version> result = new ArrayList<>(values); result.add(item); return result;
    }

    private static Map<String, List<Version>> copyFrontiers(Map<String, List<Version>> source) {
        Map<String, List<Version>> result = new TreeMap<>();
        for (Map.Entry<String, List<Version>> row : source.entrySet()) result.put(row.getKey(), new ArrayList<>(row.getValue()));
        return result;
    }

    private static EnumSet<WebDavModule> copyModules(Set<WebDavModule> source) {
        EnumSet<WebDavModule> result = EnumSet.noneOf(WebDavModule.class);
        if (source != null) result.addAll(source);
        return result;
    }

    private static boolean sameHistory(Map<String, WebDavJsonMaster.HistoryDeletion> a, Map<String, WebDavJsonMaster.HistoryDeletion> b) {
        if (a.size() != b.size()) return false;
        for (Map.Entry<String, WebDavJsonMaster.HistoryDeletion> row : a.entrySet())
            if (!SyncMergeKernel.sameHistoryDeletion(row.getValue(), b.get(row.getKey()))) return false;
        return true;
    }

    private static long sum(Iterable<Long> values) throws IOException {
        long total = 0; for (Long value : values) total = safeAdd(total, value); return total;
    }

    private static long safeAdd(long first, long second) throws IOException {
        if (first < 0 || second < 0 || first > Long.MAX_VALUE - second) throw invalid();
        return first + second;
    }

    private static byte[] unhex(String value) throws IOException {
        if (value == null || value.length() != HASH_SIZE * 2) throw invalid();
        byte[] result = new byte[HASH_SIZE];
        for (int i = 0; i < result.length; i++) {
            int high = Character.digit(value.charAt(i * 2), 16), low = Character.digit(value.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0) throw invalid();
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private static String hex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray(); char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) { int value = bytes[i] & 255; result[i * 2] = digits[value >>> 4]; result[i * 2 + 1] = digits[value & 15]; }
        return new String(result);
    }

    private static int appliedFileCount(Map<String, WebDavItem> upserts, Set<String> applied) {
        int count = 0; for (String key : applied) { WebDavItem item = upserts.get(key); if (item != null && item.file != null) count++; } return count;
    }

    private static SyncResult result(Set<String> warnings, int received, int deleted, int files, long bytes, Set<WebDavModule> changed) {
        return new SyncResult(warnings.isEmpty(), received, deleted, files, bytes, changed, new ArrayList<>(warnings));
    }

    private static SyncResult failure(String warning) {
        return new SyncResult(false, 0, 0, 0, 0, Collections.emptySet(), Collections.singletonList(warning));
    }

    private void check() throws InterruptedIOException {
        if (closed || Thread.currentThread().isInterrupted() || !allowed.getAsBoolean()) throw new InterruptedIOException("LAN sync cancelled");
    }

    @Override public void close() throws Exception {
        if (closed) return;
        closed = true;
        if (adapter instanceof AutoCloseable) ((AutoCloseable) adapter).close();
    }
}
