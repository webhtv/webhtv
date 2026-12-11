package com.fongmi.android.tv.webdav;

import com.fongmi.android.tv.bean.Backup;
import com.google.gson.JsonObject;
import java.io.*;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

import com.fongmi.android.tv.webdav.WebDavJournal.Baseline;

import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

public final class WebDavEngine {
    interface CommitAction { void run() throws Exception; }
    interface RecoveryCommit { void run(CommitAction save) throws Exception; }
    private static final String INDEX_CONTEXT = "manifest-v3";
    private static final int MAX_ATTEMPTS = 4;
    private static final long PACKAGE_RETIREMENT_GRACE_MS = TimeUnit.MINUTES.toMillis(30);
    private static final long RUN_NANOS = TimeUnit.MINUTES.toNanos(20);
    private final File directory;
    private final WebDavAdapter adapter;
    private final WebDavTransport transport;
    private final char[] passphrase;
    private final String deviceId;
    private Set<WebDavModule> rebuildModules;
    private long rebuildGeneration;
    private byte[] rebuildHash;
    private byte[] cachedSalt;
    private volatile WebDavCrypto cachedCrypto;
    private long deadline;
    private final List<byte[]> inlineBuffers = new ArrayList<>();
    private volatile boolean canceled;

    public WebDavEngine(File stateDir, WebDavAdapter adapter, WebDavTransport transport, char[] passphrase, String deviceId) {
        directory = Objects.requireNonNull(stateDir);
        this.adapter = Objects.requireNonNull(adapter);
        this.transport = Objects.requireNonNull(transport);
        if (transport.encrypted() && (passphrase == null || passphrase.length == 0 || passphrase.length > 1024)) throw new IllegalArgumentException("Invalid sync passphrase");
        if (deviceId == null || deviceId.isEmpty() || deviceId.length() > 128) throw new IllegalArgumentException("Invalid sync device identity");
        this.passphrase = transport.encrypted() ? passphrase.clone() : new char[0];
        this.deviceId = deviceId;
    }

    public void cancel() {
        canceled = true;
        transport.cancel();
        Arrays.fill(passphrase, (char) 0);
        WebDavCrypto crypto = cachedCrypto;
        if (crypto != null) crypto.clear();
    }

    public synchronized WebDavRunResult run(Set<WebDavModule> modules, Map<String, WebDavConflict.Choice> resolutions) throws Exception {
        return run(modules, resolutions, false, null);
    }

    public synchronized WebDavRunResult rebuild(Set<WebDavModule> modules) throws Exception {
        return rebuild(modules, CommitAction::run);
    }

    synchronized WebDavRunResult rebuild(Set<WebDavModule> modules, RecoveryCommit commit) throws Exception {
        return run(modules, Collections.emptyMap(), true, Objects.requireNonNull(commit));
    }

    private WebDavRunResult run(Set<WebDavModule> modules, Map<String, WebDavConflict.Choice> resolutions, boolean rebuild, RecoveryCommit commit) throws Exception {
        boolean permitted = rebuild && rebuildModules != null && rebuildModules.equals(modules);
        rebuildModules = null;
        if (rebuild && !permitted) throw refresh();
        deadline = System.nanoTime() + RUN_NANOS;
        transport.resetTransferCounts();
        try {
            check();
            EnumSet<WebDavModule> selected = EnumSet.noneOf(WebDavModule.class);
            selected.addAll(Objects.requireNonNull(modules));
            if (!Objects.requireNonNull(resolutions).isEmpty())
                return new WebDavRunResult(false, 0, 0, 0, Collections.emptyList(), Collections.emptyList(),
                        "Conflict versions changed. Sync again to refresh conflicts.");
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw new IOException("Cannot create private sync state directory");
            try (RandomAccessFile guard = new RandomAccessFile(new File(directory, ".sync-lock"), "rw");
                 FileLock lock = guard.getChannel().tryLock()) {
                if (lock == null) throw new IOException("Another sync run is active");
                clearAbandonedStages();
                return execute(selected, rebuild, commit).withTransfers(transport.uploadedFiles(), transport.downloadedFiles());
            } catch (OverlappingFileLockException e) { throw new IOException("Another sync run is active"); }
        } finally {
            for (byte[] data : inlineBuffers) Arrays.fill(data, (byte) 0);
            inlineBuffers.clear();
            if (canceled && cachedCrypto != null) {
                cachedCrypto.clear(); cachedCrypto = null; cachedSalt = null;
            }
        }
    }

    private WebDavRunResult execute(Set<WebDavModule> selected, boolean rebuild, RecoveryCommit commit) throws Exception {
        byte[] namespace = transport.namespace();
        WebDavJournal probe = new WebDavJournal(directory, namespace, new byte[16], deviceId, transport.encrypted());
        WebDavTransport.Fetched fetched = transport.fetch(this::check);
        if (rebuild && fetched.bytes != null) throw refresh();
        byte[] salt = transport.encrypted() ? fetched.bytes == null ? probe.exists() ? probe.readSalt() : WebDavCrypto.salt() : salt(fetched.bytes) : new byte[16];
        WebDavJournal journal = new WebDavJournal(directory, namespace, salt, deviceId, transport.encrypted());
        boolean initialized = journal.exists();
        if (initialized && transport.encrypted()) {
            byte[] savedSalt = journal.readSalt();
            if (!Arrays.equals(salt, savedSalt)) {
                WebDavJournal prior = new WebDavJournal(directory, namespace, savedSalt, deviceId, transport.encrypted());
                prior.load(crypto(savedSalt), this::check);
                if (prior.generation != 0 || !prior.baselines.isEmpty())
                    throw new IOException("Remote encryption vault changed; this run preserved the local baseline");
                journal.actor = prior.actor;
                initialized = false;
            }
        }
        WebDavCrypto crypto = crypto(salt);
        if (initialized) journal.load(crypto, this::check);
        WebDavProtocolState remote;
        WebDavJsonMaster remoteMaster;
        if (rebuild) {
            if (!initialized || journal.generation != rebuildGeneration || !Arrays.equals(journal.manifestHash, rebuildHash)) throw refresh();
            WebDavJournal previous = journal;
            journal = new WebDavJournal(directory, namespace, salt, deviceId, transport.encrypted());
            journal.generation = previous.generation;
            journal.manifestHash = previous.manifestHash.clone();
            journal.actor = newId();
            remote = new WebDavProtocolState();
            remote.generation = journal.generation;
            remoteMaster = new WebDavJsonMaster(remote, new TreeMap<>(), new TreeMap<>());
        } else {
            if (fetched.bytes == null && journal.generation > 0) {
                rebuildModules = EnumSet.copyOf(selected);
                rebuildGeneration = journal.generation;
                rebuildHash = journal.manifestHash.clone();
                throw new WebDavDiagnostic.Failure(new WebDavDiagnostic(WebDavDiagnostic.Stage.READ_INDEX,
                        WebDavDiagnostic.Reason.MISSING_INDEX, 404, WebDavDiagnostic.Etag.NOT_CHECKED));
            }
            remoteMaster = verify(fetched, journal, crypto);
            remote = remoteMaster.state;
        }
        WebDavSnapshot initial = adapter.capture(selected);
        Map<String, Local> local = inspect(initial, selected);
        Map<String, WebDavJsonMaster.HistoryDeletion> portableDeletes = Collections.emptyMap();
        boolean historyComplete = selected.contains(WebDavModule.HISTORY) && initial.completeModules.contains(WebDavModule.HISTORY);
        if (historyComplete) portableDeletes = adapter.historyDeletions(initial);
        check();
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            check();
            if (attempt != 0) {
                fetched = transport.fetch(this::check);
                if (rebuild && fetched.bytes != null) throw refresh();
                if (transport.encrypted() && fetched.bytes != null && !Arrays.equals(salt, salt(fetched.bytes))) {
                    if (journal.generation != 0) throw new IOException("Remote encryption vault changed during sync");
                    // A simultaneous first writer established a different salt. No local item was acknowledged yet.
                    salt = salt(fetched.bytes);
                    crypto = crypto(salt);
                    WebDavJournal replacement = new WebDavJournal(directory, namespace, salt, deviceId, transport.encrypted());
                    replacement.actor = journal.actor;
                    journal = replacement;
                    initialized = false;
                }
                if (!rebuild) { remoteMaster = verify(fetched, journal, crypto); remote = remoteMaster.state; }
            }
            historyComplete = selected.contains(WebDavModule.HISTORY) && initial.completeModules.contains(WebDavModule.HISTORY);
            if (historyComplete) {
                if (!remoteMaster.historyDeletes.isEmpty()) {
                    if (!adapter.mergeHistoryDeletions(remoteMaster.historyDeletes, initial))
                        throw new IOException("History changed before deletion events could be applied; retry sync");
                    initial = adapter.capture(selected);
                    local = inspect(initial, selected);
                    if (!initial.completeModules.contains(WebDavModule.HISTORY))
                        throw new IOException("History became incomplete while applying portable deletion events");
                }
                portableDeletes = mergeHistoryDeletions(adapter.historyDeletions(initial), remoteMaster.historyDeletes);
            } else portableDeletes = Collections.emptyMap();
            Plan plan = plan(selected, initial, local, remote, journal);
            if (rebuild || !remoteMaster.historyDeletes.keySet().containsAll(portableDeletes.keySet())) plan.changed = true;
            byte[] accepted = fetched.bytes;
            WebDavJsonMaster publication = remoteMaster;
            try (Stages stages = new Stages(directory)) {
                Map<String, WebDavItem> upserts = stageDownloads(plan, remoteMaster, local, crypto, stages);
                applyPortableHistoryDeletes(plan, upserts, portableDeletes, journal);
                Set<String> deletes = deletes(plan, local);
                if (plan.changed) {
                    if (remote.generation == Long.MAX_VALUE) throw new IOException("Sync index generation limit exceeded");
                    plan.state.generation = remote.generation + 1;
                    if (!initialized) {
                        journal.save(crypto, this::check);
                        initialized = true;
                    }
                    publication = packageUploads(plan, remoteMaster, mergeHistoryDeletions(portableDeletes, remoteMaster.historyDeletes), crypto, stages);
                    accepted = sealIndex(publication, crypto);
                    verifyHistoryPublication(initial, local, plan, journal, portableDeletes);
                    if (!transport.publish(accepted, fetched.etag, this::check)) continue;
                }
                WebDavTransport.Fetched confirmation = transport.fetch(this::check);
                if (!Arrays.equals(accepted, confirmation.bytes) || !plan.changed && !Objects.equals(fetched.etag, confirmation.etag)) continue;
                check();
                WebDavRunResult result = applyAndAcknowledge(selected, initial, local, plan, journal, crypto, accepted, upserts, deletes, rebuild, commit);
                if (result.success) {
                    try { cleanupRetired(publication, confirmation, crypto); }
                    catch (IOException cleanupError) {
                        check();
                        List<String> warnings = new ArrayList<>(result.warnings);
                        warnings.add("Retired package cleanup postponed; retry sync");
                        result = new WebDavRunResult(result.success, result.uploaded, result.downloaded, result.deleted,
                                result.conflicts, warnings, result.message);
                    }
                }
                return result;
            }
        }
        throw new IOException("The remote sync index changed repeatedly; retry sync");
    }


    private WebDavCrypto crypto(byte[] salt) throws Exception {
        if (!transport.encrypted()) return null;
        if (cachedCrypto == null || !Arrays.equals(cachedSalt, salt)) {
            if (cachedCrypto != null) cachedCrypto.clear();
            cachedCrypto = null;
            char[] input = passphrase.clone();
            try {
                check();
                cachedCrypto = WebDavCrypto.derive(input, salt, this::check);
                cachedSalt = salt.clone();
            } finally { Arrays.fill(input, (char) 0); }
        }
        return cachedCrypto;
    }

    private static IOException refresh() {
        return new IOException("Conflict versions changed. Sync again to refresh conflicts.");
    }

    private WebDavJsonMaster verify(WebDavTransport.Fetched fetched, WebDavJournal journal, WebDavCrypto crypto) throws Exception {
        if (fetched.bytes == null) {
            journal.verify(0, null);
            return new WebDavJsonMaster(new WebDavProtocolState(), new TreeMap<>(), new TreeMap<>());
        }
        WebDavJournal.LimitedBytes plain = new WebDavJournal.LimitedBytes(WebDavTransport.MAX_MANIFEST);
        byte[] payload = null;
        try {
            WebDavJsonMaster master;
            if (transport.encrypted()) {
                crypto.open(INDEX_CONTEXT, new ByteArrayInputStream(fetched.bytes), plain, WebDavTransport.MAX_MANIFEST, this::check);
                payload = plain.bytes();
                master = WebDavJsonMasterCodec.decode(payload, this::check);
            } else {
                try { master = WebDavJsonMasterCodec.decode(fetched.bytes, this::check); }
                catch (IOException malformed) {
                    throw new WebDavDiagnostic.Failure(new WebDavDiagnostic(WebDavDiagnostic.Stage.READ_INDEX,
                            WebDavDiagnostic.Reason.FORMAT, 0, WebDavDiagnostic.Etag.NOT_CHECKED));
                }
            }
            for (Entry entry : master.state.entries.values()) for (Version version : entry.versions)
                if (version.inline != null) inlineBuffers.add(version.inline);
            journal.verify(master.state.generation, sha256().digest(fetched.bytes));
            return master;
        } finally {
            if (payload != null) Arrays.fill(payload, (byte) 0);
            plain.clear();
        }
    }

    private byte[] sealIndex(WebDavJsonMaster master, WebDavCrypto crypto) throws Exception {
        byte[] payload = WebDavJsonMasterCodec.encode(master, this::check);
        if (!transport.encrypted()) return payload;
        WebDavJournal.LimitedBytes encrypted = new WebDavJournal.LimitedBytes((int) WebDavCrypto.maxSealed(WebDavTransport.MAX_MANIFEST));
        try {
            crypto.seal(INDEX_CONTEXT, new ByteArrayInputStream(payload), encrypted, payload.length, this::check);
            return encrypted.bytes();
        } finally {
            Arrays.fill(payload, (byte) 0);
            encrypted.clear();
        }
    }

    private static final class Local {
        final WebDavItem item;
        final byte[] hash;
        final long size;
        Local(WebDavItem item, byte[] hash, long size) { this.item = item; this.hash = hash; this.size = size; }
        boolean matches(Version v) {
            return !v.deleted() && v.file == (item.file != null) && v.size == size && Arrays.equals(v.hash, hash);
        }
        String stamp() { return WebDavJournal.hex(hash) + ':' + size + ':' + (item.file != null) + ':' + item.binding; }
    }

    private Map<String, Local> inspect(WebDavSnapshot snapshot, Set<WebDavModule> selected) throws Exception {
        if (snapshot == null || !selected.containsAll(snapshot.completeModules)) throw invalid();
        bound(snapshot.items.size(), MAX_ITEMS, "local items");
        bound(snapshot.activeBindings.size(), MAX_ITEMS, "local source bindings");
        for (String binding : snapshot.activeBindings) if (binding == null || binding.isEmpty() || binding.length() > 4096) throw invalid();
        bound(snapshot.partialHistory.size(), MAX_ITEMS, "partial history items");
        for (String key : snapshot.partialHistory) {
            WebDavItem item = snapshot.items.get(key);
            if (!selected.contains(WebDavModule.HISTORY) || snapshot.completeModules.contains(WebDavModule.HISTORY)
                    || item == null || item.module != WebDavModule.HISTORY || !key.startsWith("db/history/")
                    || item.data == null || item.binding.isEmpty() || !snapshot.activeBindings.contains(item.binding)) throw invalid();
        }
        Map<String, Local> local = new TreeMap<>();
        long total = 0, inline = 0;
        for (Map.Entry<String, WebDavItem> row : snapshot.items.entrySet()) {
            check();
            WebDavItem item = row.getValue();
            if (item == null || !validKey(item.key) || !item.key.equals(row.getKey()) || !WebDavModule.enables(item.key, item.module, selected)
                    || item.binding.length() > 4096 || (item.data == null) == (item.file == null)) throw invalid();
            if (!snapshot.canRead(item.key, item.module)) continue;
            MessageDigest hash = sha256();
            long size = item.file == null ? item.data.length : item.file.length();
            if (size < 0 || size > (item.file == null ? MAX_DATA : MAX_FILE) || (total += size) > MAX_CAPTURE
                    || item.data != null && (inline += size) > MAX_STAGED_DATA)
                throw new IOException("Local sync payload exceeds size limit");
            if (item.data != null) hash.update(item.data);
            else {
                if (!item.file.isFile()) throw new IOException("Local sync file disappeared during capture");
                long read = 0;
                try (InputStream in = new BufferedInputStream(new FileInputStream(item.file))) {
                    byte[] buffer = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        check();
                        if (n == 0 || (read += n) > size) throw new IOException("Local sync file changed during capture");
                        hash.update(buffer, 0, n);
                    }
                }
                if (read != size) throw new IOException("Local sync file changed during capture");
            }
            local.put(item.key, new Local(item, hash.digest(), size));
        }
        return local;
    }

    private static Set<String> ids(List<Version> versions) {
        Set<String> ids = new HashSet<>();
        for (Version version : versions) ids.add(version.id);
        return ids;
    }

    private static final class Plan {
        final WebDavProtocolState state = new WebDavProtocolState();
        final Map<String, Version> desired = new TreeMap<>();
        final Map<String, Local> uploads = new TreeMap<>();
        final Map<String, Baseline> acknowledgements = new TreeMap<>();
        final Set<String> historyChanges = new HashSet<>();
        final LinkedHashSet<String> warnings = new LinkedHashSet<>();
        boolean changed;
        int published;
    }

    private Plan plan(Set<WebDavModule> selected, WebDavSnapshot initial, Map<String, Local> local, WebDavProtocolState remote, WebDavJournal journal) throws Exception {
        Plan plan = new Plan();
        plan.state.generation = remote.generation;
        plan.state.entries.putAll(remote.entries);
        int inlineTotal = 0;
        for (Entry entry : remote.entries.values()) inlineTotal += inlineSize(entry.versions);
        addCaptureWarnings(plan, initial, journal);
        if (!initial.completeModules.containsAll(selected)) plan.warnings.add(initial.partialHistory.isEmpty()
                ? "Some selected modules were incomplete and were left unchanged"
                : "Some selected modules were incomplete; only verified history items could sync");
        SortedSet<String> keys = new TreeSet<>(local.keySet());
        keys.addAll(remote.entries.keySet()); keys.addAll(journal.baselines.keySet());
        for (String key : keys) {
            check();
            Local here = local.get(key);
            Entry there = remote.entries.get(key);
            Baseline previous = journal.baselines.get(key);
            WebDavModule module = here != null ? here.item.module : localOwner(key, there != null ? there.module : previous.module);
            boolean partial = initial.partialHistory.contains(key);
            if (!initial.canRead(key, module)) continue;
            if (there != null && localOwner(key, there.module) != module || previous != null && localOwner(key, previous.module) != module)
                throw new IOException("A sync item changed module ownership");
            WebDavModule wireOwner = legacySetting(key, module) ? WebDavModule.SPIDER : module;
            List<Version> stored = there == null ? Collections.emptyList() : there.versions;
            if (partial && (here == null || there != null && (stored.size() != 1 || stored.get(0).deleted()))) continue;
            List<Version> versions = causalFrontier(stored);
            Version base = previous == null ? null : previous.version;
            boolean localEdit = here != null && (base == null || !here.matches(base)
                    || hasUnacknowledgedOwnEdit(stored, base, journal.actor));
            if (localEdit && alreadyRepresented(here, stored, base, journal.actor)) localEdit = false;
            boolean localDelete = here == null && base != null && !base.deleted()
                    && WebDavModule.enables(key, module, journal.complete) && !previous.binding.isEmpty() && initial.activeBindings.contains(previous.binding);
            if (here == null && base != null && !base.deleted() && !localDelete && there != null && !allDeleted(versions))
                plan.warnings.add("A missing item had no continuous verified source; no deletion was inferred");
            Version candidate = null;
            if (localEdit || localDelete && (!module.recordLike() || !allDeleted(versions))
                    && !alreadyRepresented(null, stored, base, journal.actor)) {
                SortedMap<String, Long> clock = nextClock(base == null ? Collections.emptyList() : Collections.singletonList(base), stored, journal.actor);
                candidate = here == null ? new Version(newId(), clock, null, null, 0, System.currentTimeMillis(), false)
                        : new Version(newId(), clock, newId(), here.hash, here.size, here.item.modifiedAt, here.item.file != null);
                if (base != null) versions.removeIf(v -> v.id.equals(base.id));
                versions.add(candidate);
            }
            if (versions.isEmpty()) continue;
            if (candidate != null) versions = causalFrontier(versions);
            // Concurrent operations remain concurrent on the wire. Publishing a synthetic joined event would
            // turn a stale edit observed during sync into a new operation and can erase a later recreation.
            SortedMap<String, Long> observedClock = join(versions);
            Version target = Collections.max(versions, WebDavEngine::compareVersions);
            if (module.recordLike()) {
                if (versions.size() > 1) target = target.withClock(observedClock);
                versions = new ArrayList<>(Collections.singletonList(target));
            }
            versions.sort(Comparator.comparing(v -> v.id));
            bound(versions.size(), MAX_VARIANTS, "conflict variants");
            Set<String> storedIds = ids(stored);
            if (there == null || !storedIds.equals(ids(versions))) {
                plan.changed = true;
                if (there != null) inlineTotal -= inlineSize(there.versions);
                inlineTotal += inlineSize(versions);
                if (candidate != null && here != null && here.item.file == null && here.size <= MAX_INLINE
                        && inlineTotal + here.size <= MAX_INLINE_TOTAL && containsObject(versions, candidate.object)) {
                    byte[] data = here.item.data.clone();
                    inlineBuffers.add(data);
                    if (!Arrays.equals(here.hash, sha256().digest(data))) throw new IOException("Local sync payload changed before upload");
                    for (int i = 0; i < versions.size(); i++) {
                        Version version = versions.get(i);
                        if (candidate.object.equals(version.object)) {
                            Version inline = new Version(version.id, version.clock, version.object, version.hash,
                                    version.size, version.modifiedAt, false, data);
                            versions.set(i, inline);
                            if (target == version) target = inline;
                        }
                    }
                    inlineTotal += data.length;
                }
                if (there != null && there.module != wireOwner) {
                    for (int i = 0; i < versions.size(); i++) {
                        Version old = versions.get(i);
                        if (old.deleted() || old.inline != null || !storedIds.contains(old.id)) continue;
                        // The original member ID must stay unique if an untouched sibling still references the old ZIP.
                        Version moved = new Version(newId(), old.clock, old.object, old.hash, old.size, old.modifiedAt, old.file);
                        versions.set(i, moved);
                        if (target == old) target = moved;
                    }
                }
                plan.state.entries.put(key, new Entry(wireOwner, versions));
                if (module == WebDavModule.HISTORY) plan.historyChanges.add(key);
                if (candidate != null && containsObject(versions, candidate.object)) {
                    plan.published++;
                    if (here != null) {
                        for (Version version : versions) if (candidate.object.equals(version.object) && version.inline == null)
                            plan.uploads.put(version.id, here);
                    }
                }
            }
            for (Version version : versions) if (!version.deleted() && version.inline == null
                    && !storedIds.contains(version.id)
                    && here != null && here.matches(version)) plan.uploads.put(version.id, here);
            String binding = here != null ? here.item.binding : previous != null ? previous.binding : "";
            plan.desired.put(key, target);
            // A subsequent local edit observes the complete frontier only after the winner is applied and verified.
            Version observed = observedVersion(target, observedClock);
            plan.acknowledgements.put(key, new Baseline(module, observed, binding));
        }
        bound(plan.state.entries.size(), MAX_ITEMS, "index entries");
        return plan;
    }

    private static Version observedVersion(Version value, SortedMap<String, Long> clock) {
        return new Version(value.id, clock, value.object, value.hash, value.size, value.modifiedAt, value.file);
    }

    private static boolean legacySetting(String key, WebDavModule owner) {
        return (owner == WebDavModule.SPIDER || owner == WebDavModule.SETTINGS) && key.startsWith("pref/") && LegacySettings.OWNERS.containsKey(key);
    }

    private static WebDavModule localOwner(String key, WebDavModule stored) {
        return legacySetting(key, stored) ? LegacySettings.OWNERS.get(key) : stored;
    }

    private static final class LegacySettings {
        // These fork preferences are SPIDER here but some v3 clients published them under SETTINGS.
        static final Map<String, WebDavModule> OWNERS = owners();

        private static Map<String, WebDavModule> owners() {
            Map<String, WebDavModule> owners = new HashMap<>();
            for (String name : new String[]{
                    "ai_ad_detection", "ai_config", "ai_recommendation", "ai_title_extraction",
                    "audio_config", "auto_skip_intro_outro", "builtin_hls_rule_overrides", "custom_aspect_height",
                    "custom_aspect_width", "detail_interaction_mode", "detail_open_mode", "detail_theme_mode",
                    "disabled_default_rule_ids", "disabled_group_rule_ids", "display_mini", "display_progress",
                    "display_size", "display_time", "display_title", "display_traffic",
                    "episode_history", "following_enabled", "following_notifications", "following_server_import",
                    "following_source_probe", "github_proxy", "github_proxy_enabled", "github_proxy_mode",
                    "global_history_mode", "history_aggregation_by_tmdb", "interface_failover_mode", "interface_order_vod",
                    "personal_recommendation", "playback_overlay_enabled", "player_failure_fallback", "player_osd_media_badge_position",
                    "player_osd_media_badges", "player_osd_media_badges_persist", "short_drama_config", "site_names",
                    "subtitle_ai_chunk_count", "subtitle_ai_max_concurrency", "theme_mode", "theme_profile_v2_json",
                    "theme_profile_v2_last_good", "theme_profile_v2_schema", "tmdb_config", "tmdb_detail_backdrop_slide",
                    "tmdb_detail_theme", "tmdb_enabled", "tmdb_model", "touch_optimized",
                    "user_ad_rules", "user_group_rules", "web_home_theme_enabled", "web_home_theme_url"
            }) {
                JsonObject row = new JsonObject();
                row.addProperty("name", name);
                String key = WebDavDataCodec.identity("pref", row, null);
                String local = Backup.webDavPreferenceOwner(name);
                if (WebDavModule.SPIDER.id().equals(local)) owners.put(key, WebDavModule.SPIDER);
                else if (WebDavModule.SETTINGS.id().equals(local)) owners.put(key, WebDavModule.SETTINGS);
            }
            return owners;
        }
    }

    private static SortedMap<String, Long> nextClock(Collection<Version> previous, List<Version> current, String actor) throws IOException {
        SortedMap<String, Long> clock = join(previous);
        long counter = clock.getOrDefault(actor, 0L);
        for (Version version : current) counter = Math.max(counter, version.clock.getOrDefault(actor, 0L));
        if (counter == Long.MAX_VALUE) throw new IOException("Sync causal counter limit exceeded");
        clock.put(actor, counter + 1);
        bound(clock.size(), MAX_ACTORS, "causal actors");
        return clock;
    }

    private static boolean hasUnacknowledgedOwnEdit(List<Version> stored, Version base, String actor) {
        if (base == null) return false;
        for (Version version : stored) if (version.clock.getOrDefault(actor, 0L) > base.clock.getOrDefault(actor, 0L)
                && dominates(version.clock, base.clock)) return true;
        return false;
    }

    private static boolean alreadyRepresented(Local local, List<Version> stored, Version base, String actor) {
        for (Version version : stored) {
            if (local == null ? !version.deleted() : !local.matches(version) || local.item.modifiedAt > version.modifiedAt) continue;
            // On bootstrap matching data is not an edit. With a baseline, suppress only a replay of our own write.
            if (base == null || version.clock.getOrDefault(actor, 0L) > base.clock.getOrDefault(actor, 0L)
                    && dominates(version.clock, base.clock)) return true;
            // Equivalent live values need no extra branch unless the user is reverting an already observed value.
            if (local != null && local.item.modifiedAt == version.modifiedAt
                    && !dominates(base.clock, version.clock) && !base.clock.equals(version.clock)) return true;
        }
        return false;
    }

    private static List<Version> causalFrontier(List<Version> versions) {
        List<Version> frontier = new ArrayList<>();
        for (Version version : versions) {
            boolean dominated = false;
            for (Version other : versions) {
                if (other != version && WebDavProtocolState.dominates(other.clock, version.clock)) {
                    dominated = true; break;
                }
            }
            if (!dominated) frontier.add(version);
        }
        return frontier;
    }

    private static boolean allDeleted(List<Version> versions) {
        if (versions.isEmpty()) return false;
        for (Version v : versions) if (!v.deleted()) return false;
        return true;
    }

    private static boolean containsObject(List<Version> versions, String object) {
        for (Version v : versions) if (Objects.equals(v.object, object)) return true;
        return false;
    }

    private static int compareModifiedAt(long a, long b) {
        if (a > 0 && b <= 0) return 1;
        if (a <= 0 && b > 0) return -1;
        return a > 0 ? Long.compare(a, b) : 0;
    }

    private static int compareVersions(Version a, Version b) {
        int result = Boolean.compare(a.deleted(), b.deleted());
        if (result == 0) result = compareModifiedAt(a.modifiedAt, b.modifiedAt);
        if (result == 0 && !a.deleted()) {
            for (int i = 0; i < HASH_SIZE && result == 0; i++) result = Integer.compare(a.hash[i] & 255, b.hash[i] & 255);
            if (result == 0) result = Boolean.compare(a.file, b.file);
            if (result == 0) result = Long.compare(a.size, b.size);
        }
        return result != 0 ? result : a.id.compareTo(b.id);
    }

    private static SortedMap<String, WebDavJsonMaster.HistoryDeletion> mergeHistoryDeletions(
            Map<String, WebDavJsonMaster.HistoryDeletion> first, Map<String, WebDavJsonMaster.HistoryDeletion> second) throws IOException {
        SortedMap<String, WebDavJsonMaster.HistoryDeletion> merged = new TreeMap<>();
        for (Map<String, WebDavJsonMaster.HistoryDeletion> events : Arrays.asList(first, second)) {
            if (events == null) throw invalid();
            for (Map.Entry<String, WebDavJsonMaster.HistoryDeletion> row : events.entrySet()) {
                WebDavJsonMaster.HistoryDeletion event = row.getValue();
                if (event == null || !Objects.equals(row.getKey(), event.id)) throw invalid();
                WebDavJsonMaster.HistoryDeletion previous = merged.putIfAbsent(row.getKey(), event);
                if (previous != null && !sameHistoryDeletion(previous, event)) throw invalid();
            }
        }
        bound(merged.size(), MAX_ITEMS, "history deletion events");
        return merged;
    }

    private void applyPortableHistoryDeletes(Plan plan, Map<String, WebDavItem> upserts,
            Map<String, WebDavJsonMaster.HistoryDeletion> events, WebDavJournal journal) throws Exception {
        if (events.isEmpty()) return;
        for (Map.Entry<String, WebDavItem> row : new ArrayList<>(upserts.entrySet())) {
            check();
            String key = row.getKey();
            WebDavItem item = row.getValue();
            if (item.module != WebDavModule.HISTORY || !adapter.historyDeleted(item, events)) continue;
            Entry current = plan.state.entries.get(key);
            Baseline prior = plan.acknowledgements.get(key);
            if (current == null || current.module != WebDavModule.HISTORY || prior == null) throw invalid();
            long deletedAt = 0;
            for (WebDavJsonMaster.HistoryDeletion event : events.values())
                if (adapter.historyDeleted(item, Collections.singletonMap(event.id, event))) deletedAt = Math.max(deletedAt, event.deletedAt);
            Version deleted = new Version(newId(), nextClock(current.versions, current.versions, journal.actor), null, null, 0, deletedAt, false);
            for (Version version : current.versions) plan.uploads.remove(version.id);
            plan.state.entries.put(key, new Entry(WebDavModule.HISTORY, Collections.singletonList(deleted)));
            plan.desired.put(key, deleted);
            plan.acknowledgements.put(key, new Baseline(WebDavModule.HISTORY, deleted, prior.binding));
            plan.historyChanges.add(key);
            plan.changed = true;
            plan.published++;
            upserts.remove(key);
        }
    }

    private Map<String, WebDavItem> stageDownloads(Plan plan, WebDavJsonMaster master, Map<String, Local> local, WebDavCrypto crypto, Stages stages) throws Exception {
        Map<String, WebDavItem> upserts = new TreeMap<>();
        Map<String, List<VersionRef>> needed = new TreeMap<>();
        long total = 0, memory = 0;
        for (Map.Entry<String, Version> row : plan.desired.entrySet()) {
            check();
            String key = row.getKey();
            Entry output = plan.state.entries.get(key);
            Local current = local.get(key);
            Baseline target = plan.acknowledgements.get(key);
            for (Version v : output.versions) {
                if (v.deleted()) continue;
                boolean apply = v.id.equals(row.getValue().id) && (current == null || !current.matches(v));
                WebDavJsonMaster.PackageInfo source = master.packages.get(v.object);
                // A changed fork preference can carry an older ZIP member under the previous wire owner.
                boolean repack = source != null && source.module != output.module;
                if (!apply && !repack) continue;
                if ((total += v.size) > MAX_CAPTURE || !v.file && (memory += v.size) > MAX_STAGED_DATA)
                    throw new IOException("Downloaded sync payload exceeds size limit");
                if (v.inline != null) {
                    if (apply) upserts.put(key, new WebDavItem(key, target.module, v.inline, v.modifiedAt, target.binding));
                    continue;
                }
                Entry input = master.state.entries.get(key);
                if (source == null || input == null || source.module != input.module) throw invalid();
                needed.computeIfAbsent(v.object, ignored -> new ArrayList<>()).add(new VersionRef(key, output.module, v));
            }
        }
        for (Map.Entry<String, List<VersionRef>> packageNeed : needed.entrySet()) {
            check();
            String packageId = packageNeed.getKey();
            WebDavJsonMaster.PackageInfo descriptor = master.packages.get(packageId);
            File cloudPackage = stages.file();
            transport.getPackage(packageId, cloudPackage, this::check);
            if (cloudPackage.length() != descriptor.size || !MessageDigest.isEqual(descriptor.hash, digestFile(cloudPackage))) throw invalid();
            File zip = cloudPackage;
            if (transport.encrypted()) {
                zip = stages.file();
                try (InputStream in = new BufferedInputStream(new FileInputStream(cloudPackage));
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(zip))) {
                    crypto.open("bundle-v3:" + packageId, in, out, WebDavBundleCodec.MAX_PACKAGE_BYTES, this::check);
                }
            }
            File unpackDirectory = new File(directory, "dav-unpack-" + newId());
            if (!unpackDirectory.mkdir()) throw new IOException("Unable to create sync package staging directory");
            try {
                SortedMap<String, File> members = WebDavBundleCodec.unpack(zip, descriptor.members, unpackDirectory, MAX_FILE, MAX_CAPTURE, this::check);
                if (!members.keySet().equals(descriptor.members)) throw invalid();
                for (VersionRef ref : packageNeed.getValue()) {
                    String key = ref.key; Version v = ref.version;
                    String memberId = packageMember(master, key, v);
                    Baseline target = plan.acknowledgements.get(key); File member = members.get(memberId);
                    if (target == null || member == null || member.length() != v.size) throw invalid();
                    MessageDigest digest = sha256(); WebDavItem item; long copied = 0;
                    try (InputStream in = new DigestInputStream(new BufferedInputStream(new FileInputStream(member)), digest)) {
                        if (v.file) {
                            File plain = stages.file();
                            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(plain))) {
                                byte[] buffer = new byte[32 * 1024]; int n;
                                while ((n = in.read(buffer)) != -1) { check(); copied += n; if (copied > v.size) throw invalid(); out.write(buffer, 0, n); }
                            }
                            if (copied != v.size || plain.length() != v.size) throw invalid();
                            item = new WebDavItem(key, target.module, plain, v.modifiedAt, target.binding);
                        } else {
                            ByteArrayOutputStream out = new ByteArrayOutputStream((int) v.size); byte[] buffer = new byte[32 * 1024]; int n;
                            while ((n = in.read(buffer)) != -1) { check(); copied += n; if (copied > v.size) throw invalid(); out.write(buffer, 0, n); }
                            if (copied != v.size) throw invalid();
                            item = new WebDavItem(key, target.module, out.toByteArray(), v.modifiedAt, target.binding);
                        }
                    }
                    if (!MessageDigest.isEqual(v.hash, digest.digest())) throw invalid();
                    Local current = local.get(key);
                    if (plan.desired.get(key).id.equals(v.id) && (current == null || !current.matches(v))) upserts.put(key, item);
                    if (descriptor.module != ref.module || !memberId.equals(v.id)) plan.uploads.put(v.id, new Local(item, v.hash, v.size));
                }
            } finally {
                File[] leftovers = unpackDirectory.listFiles();
                if (leftovers != null) for (File leftover : leftovers) leftover.delete();
                unpackDirectory.delete();
            }
        }
        return upserts;
    }

    private static String packageMember(WebDavJsonMaster master, String key, Version version) throws IOException {
        WebDavJsonMaster.PackageInfo descriptor = master.packages.get(version.object);
        if (descriptor != null && descriptor.members.contains(version.id)) return version.id;
        Entry entry = master.state.entries.get(key);
        if (descriptor != null && entry != null) for (Version source : entry.versions)
            if (Objects.equals(source.object, version.object) && sameContent(source, version) && descriptor.members.contains(source.id)) return source.id;
        throw invalid();
    }

    private static Set<String> deletes(Plan plan, Map<String, Local> local) {
        Set<String> deletes = new TreeSet<>();
        for (Map.Entry<String, Version> row : plan.desired.entrySet()) if (row.getValue().deleted() && local.containsKey(row.getKey())) deletes.add(row.getKey());
        return deletes;
    }

    private static final class VersionRef {
        final String key; final WebDavModule module; final Version version;
        VersionRef(String key, WebDavModule module, Version version) { this.key = key; this.module = module; this.version = version; }
    }

    private WebDavJsonMaster packageUploads(Plan plan, WebDavJsonMaster remote, Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes, WebDavCrypto crypto, Stages stages) throws Exception {
        Map<String, VersionRef> refsByVersion = new HashMap<>();
        for (Map.Entry<String, Entry> entry : plan.state.entries.entrySet()) for (Version version : entry.getValue().versions)
            if (!version.deleted() && version.inline == null)
                refsByVersion.put(version.id, new VersionRef(entry.getKey(), entry.getValue().module, version));
        Map<WebDavModule, SortedMap<String, File>> membersByModule = new EnumMap<>(WebDavModule.class);
        Map<String, String> versionPackage = new HashMap<>();
        for (Map.Entry<String, Local> upload : plan.uploads.entrySet()) {
            check();
            VersionRef ref = refsByVersion.get(upload.getKey());
            if (ref == null) throw invalid();
            WebDavModule module = ref.module;
            Local local = upload.getValue();
            File payload = stages.file();
            MessageDigest digest = sha256();
            long copied = 0;
            try (InputStream in = local.item.file == null ? new ByteArrayInputStream(local.item.data) : new BufferedInputStream(new FileInputStream(local.item.file));
                 OutputStream out = new DigestOutputStream(new BufferedOutputStream(new FileOutputStream(payload)), digest)) {
                byte[] buffer = new byte[32 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    check(); copied += n;
                    if (copied > local.size || copied > MAX_FILE) throw invalid();
                    out.write(buffer, 0, n);
                }
            }
            if (copied != local.size || !MessageDigest.isEqual(local.hash, digest.digest())) throw new IOException("Local sync payload changed before package creation");
            SortedMap<String, File> members = membersByModule.computeIfAbsent(module, ignored -> new TreeMap<>());
            if (members.put(ref.version.id, payload) != null) throw invalid();
        }
        SortedMap<String, WebDavJsonMaster.PackageInfo> packages = new TreeMap<>(remote.packages);
        SortedMap<String, Long> retired = new TreeMap<>(remote.retired);
        for (Map.Entry<WebDavModule, SortedMap<String, File>> group : membersByModule.entrySet()) {
            check();
            String packageId;
            do { packageId = newId(); } while (packages.containsKey(packageId) || retired.containsKey(packageId));
            File zip = stages.file();
            WebDavBundleCodec.pack(group.getValue(), zip, this::check);
            File cloudPackage = zip;
            if (transport.encrypted()) {
                cloudPackage = stages.file();
                try (InputStream in = new BufferedInputStream(new FileInputStream(zip));
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(cloudPackage))) {
                    crypto.seal("bundle-v3:" + packageId, in, out, zip.length(), this::check);
                }
            }
            if (cloudPackage.length() > WebDavTransport.MAX_PACKAGE_BYTES) throw invalid();
            byte[] hash = digestFile(cloudPackage);
            transport.putPackage(packageId, cloudPackage, this::check);
            File readback = stages.file();
            transport.getPackage(packageId, readback, this::check);
            if (readback.length() != cloudPackage.length() || !MessageDigest.isEqual(hash, digestFile(readback))) throw invalid();
            packages.put(packageId, new WebDavJsonMaster.PackageInfo(packageId, group.getKey(), hash, cloudPackage.length(), group.getValue().keySet()));
            for (String versionId : group.getValue().keySet()) {
                versionPackage.put(versionId, packageId);
            }
        }
        Map<String, Version> rewritten = new HashMap<>();
        for (Entry entry : plan.state.entries.values()) {
            List<Version> versions = new ArrayList<>(entry.versions.size());
            for (Version version : entry.versions) {
                String packageId = versionPackage.get(version.id);
                Version next = packageId == null ? version : new Version(version.id, version.clock, packageId, version.hash, version.size, version.modifiedAt, version.file);
                versions.add(next); rewritten.put(next.id, next);
            }
            entry.versions.clear(); entry.versions.addAll(versions);
        }
        for (Map.Entry<String, Version> row : new ArrayList<>(plan.desired.entrySet())) {
            Version next = rewritten.get(row.getValue().id);
            if (next == null) continue;
            plan.desired.put(row.getKey(), next);
            Baseline baseline = plan.acknowledgements.get(row.getKey());
            if (baseline != null && next != row.getValue()) plan.acknowledgements.put(row.getKey(),
                    new Baseline(baseline.module, observedVersion(next, baseline.version.clock), baseline.binding));
        }
        Set<String> referenced = new HashSet<>();
        for (Entry entry : plan.state.entries.values()) for (Version version : entry.versions)
            if (!version.deleted() && version.inline == null) referenced.add(version.object);
        for (String packageId : new ArrayList<>(packages.keySet())) if (!referenced.contains(packageId)) {
            packages.remove(packageId); retired.putIfAbsent(packageId, System.currentTimeMillis());
        }
        return new WebDavJsonMaster(plan.state, packages, retired, new TreeMap<>(historyDeletes));
    }

    private void cleanupRetired(WebDavJsonMaster master, WebDavTransport.Fetched confirmed, WebDavCrypto crypto) throws Exception {
        long now = System.currentTimeMillis();
        Set<String> referenced = new HashSet<>();
        for (Entry entry : master.state.entries.values()) for (Version version : entry.versions)
            if (!version.deleted() && version.inline == null) referenced.add(version.object);
        Set<String> eligible = new TreeSet<>();
        for (Map.Entry<String, Long> retired : master.retired.entrySet()) {
            String id = retired.getKey();
            if (!master.packages.containsKey(id) && !referenced.contains(id) && retired.getValue() <= now
                    && now - retired.getValue() >= PACKAGE_RETIREMENT_GRACE_MS) eligible.add(id);
        }
        if (eligible.isEmpty() || master.state.generation == Long.MAX_VALUE) return;
        WebDavTransport.Fetched latest = transport.fetch(this::check);
        if (!Arrays.equals(confirmed.bytes, latest.bytes) || !Objects.equals(confirmed.etag, latest.etag)) return;
        SortedMap<String, Long> remaining = new TreeMap<>(master.retired);
        for (String id : eligible) {
            transport.deletePackage(id, this::check);
            remaining.remove(id);
        }
        WebDavProtocolState state = new WebDavProtocolState();
        state.generation = master.state.generation + 1;
        state.entries.putAll(master.state.entries);
        byte[] bytes = sealIndex(new WebDavJsonMaster(state, master.packages, remaining, master.historyDeletes), crypto);
        if (transport.publish(bytes, latest.etag, this::check)
                && !Arrays.equals(bytes, transport.fetch(this::check).bytes)) throw new IOException("Package cleanup publication was not confirmed");
    }

    private byte[] digestFile(File file) throws Exception {
        MessageDigest digest = sha256();
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[32 * 1024]; int n;
            while ((n = in.read(buffer)) != -1) { check(); digest.update(buffer, 0, n); }
        }
        return digest.digest();
    }

    private void addCaptureWarnings(Plan plan, WebDavSnapshot snapshot, WebDavJournal journal) {
        plan.warnings.addAll(snapshot.warnings);
        for (Map.Entry<String, WebDavModule> root : snapshot.absentImplicitRoots.entrySet()) {
            for (String key : journal.baselines.keySet()) {
                if (underRoot(key, root.getKey())) {
                    plan.warnings.add(root.getValue().id() + ": absent source; deletion inference disabled");
                    break;
                }
            }
        }
    }

    private static boolean underRoot(String key, String root) {
        return key.equals(root) || key.startsWith(root + "/");
    }

    private static boolean sameHistoryDeletion(WebDavJsonMaster.HistoryDeletion first, WebDavJsonMaster.HistoryDeletion second) {
        return first != null && second != null && Objects.equals(first.id, second.id) && Objects.equals(first.sourceId, second.sourceId)
                && first.configType == second.configType && Objects.equals(first.scope, second.scope)
                && Objects.equals(first.historyKey, second.historyKey) && Objects.equals(first.siteKey, second.siteKey)
                && Objects.equals(first.vodId, second.vodId) && first.deletedAt == second.deletedAt;
    }

    private static boolean sameHistoryDeletions(Map<String, WebDavJsonMaster.HistoryDeletion> first,
            Map<String, WebDavJsonMaster.HistoryDeletion> second) {
        if (first.size() != second.size()) return false;
        for (Map.Entry<String, WebDavJsonMaster.HistoryDeletion> row : first.entrySet())
            if (!Objects.equals(row.getKey(), row.getValue().id) || !sameHistoryDeletion(row.getValue(), second.get(row.getKey()))) return false;
        return true;
    }

    private void verifyHistoryPublication(WebDavSnapshot initial, Map<String, Local> local, Plan plan, WebDavJournal journal,
            Map<String, WebDavJsonMaster.HistoryDeletion> portableDeletes) throws Exception {
        if (plan.historyChanges.isEmpty() && portableDeletes.isEmpty()) return;
        Set<WebDavModule> scope = Collections.singleton(WebDavModule.HISTORY);
        WebDavSnapshot current = adapter.capture(scope);
        if (!sameHistoryDeletions(portableDeletes, adapter.historyDeletions(current)))
            throw new IOException("History deletion events changed before publication; retry sync");
        Map<String, Local> observed = inspect(current, scope);
        for (String key : plan.historyChanges) {
            Local before = local.get(key), now = observed.get(key);
            boolean complete = current.completeModules.contains(WebDavModule.HISTORY);
            if (!complete && (!initial.partialHistory.contains(key) || !current.partialHistory.contains(key)))
                throw new IOException("History changed before publication; retry sync");
            if (before != null ? now == null || !before.stamp().equals(now.stamp()) : now != null)
                throw new IOException("History changed before publication; retry sync");
            Baseline prior = journal.baselines.get(key);
            if (before == null && prior != null && !prior.version.deleted() && !current.activeBindings.contains(prior.binding))
                throw new IOException("History source changed before publication; retry sync");
        }
    }

    private WebDavRunResult applyAndAcknowledge(Set<WebDavModule> selected, WebDavSnapshot initial, Map<String, Local> local, Plan plan,
            WebDavJournal journal, WebDavCrypto crypto, byte[] accepted, Map<String, WebDavItem> upserts, Set<String> deletes,
            boolean rebuild, RecoveryCommit commit) throws Exception {
        Set<String> requested = new HashSet<>(upserts.keySet());
        requested.addAll(deletes);
        Set<String> applied = Collections.emptySet();
        if (!requested.isEmpty()) {
            check();
            WebDavApplyResult result = adapter.apply(upserts, deletes, initial);
            check();
            if (result == null || !requested.containsAll(result.applied)) throw invalid();
            applied = result.applied;
            plan.warnings.addAll(result.warnings);
        }
        WebDavSnapshot after = adapter.capture(selected);
        Map<String, Local> observed = inspect(after, selected);
        boolean exact = true;
        int downloaded = 0, deleted = 0;
        for (Map.Entry<String, Baseline> ack : plan.acknowledgements.entrySet()) {
            check();
            String key = ack.getKey();
            Baseline row = ack.getValue();
            Local now = observed.get(key);
            Local before = local.get(key);
            boolean requestedApply = requested.contains(key);
            boolean readable = WebDavModule.enables(key, row.module, after.completeModules)
                    || !row.version.deleted() && initial.partialHistory.contains(key) && after.canRead(key, row.module);
            if (!readable || (requestedApply && !applied.contains(key))
                    || (row.version.deleted() ? now != null : now == null || !now.matches(row.version))
                    || (before != null && now != null && !before.item.binding.equals(now.item.binding))) {
                exact = false;
                continue;
            }
            if (row.version.deleted() && before == null && !journal.baselines.containsKey(key)
                    && after.absentImplicitRoots.keySet().stream().anyMatch(root -> underRoot(key, root))) continue;
            String binding = now == null ? row.binding : now.item.binding;
            journal.baselines.put(key, new Baseline(row.module, row.version, binding));
            if (requestedApply) if (row.version.deleted()) deleted++; else downloaded++;
        }
        if (!exact) plan.warnings.add("Some local changes were not acknowledged; retry after reviewing the local data");
        addCaptureWarnings(plan, after, journal);
        journal.complete.clear();
        journal.complete.addAll(initial.completeModules);
        journal.complete.retainAll(after.completeModules);
        journal.observed(plan.state.generation, accepted == null ? null : sha256().digest(accepted));
        List<String> warnings = new ArrayList<>(plan.warnings);
        boolean success = warnings.isEmpty();
        if (!rebuild) journal.save(crypto, this::check);
        else if (success) commit.run(() -> journal.save(crypto, this::check));
        return new WebDavRunResult(success, plan.published, downloaded, deleted, Collections.emptyList(), warnings,
                success ? "WebDAV sync complete" : "WebDAV sync completed with warnings");
    }

    private static byte[] salt(byte[] encrypted) throws IOException { return WebDavCrypto.readSalt(new ByteArrayInputStream(encrypted)); }
    private static MessageDigest sha256() throws Exception { return MessageDigest.getInstance("SHA-256"); }

    private void check() throws InterruptedIOException {
        if (canceled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("WebDAV sync canceled");
        if (System.nanoTime() - deadline >= 0) throw new InterruptedIOException("WebDAV sync deadline exceeded");
        transport.checkAllowed();
    }

    private void clearAbandonedStages() throws IOException {
        File[] stale = directory.listFiles((dir, name) -> name.startsWith("dav-stage-") && name.endsWith(".tmp"));
        if (stale == null) throw new IOException("Could not inspect private sync stages");
        for (File path : stale) {
            check();
            if (path.isFile() && !path.delete()) throw new IOException("Could not clear abandoned sync stage");
        }
    }

    private static final class Stages implements AutoCloseable {
        private final File directory;
        private final List<File> files = new ArrayList<>();
        Stages(File directory) { this.directory = directory; }
        File file() throws IOException {
            File file = File.createTempFile("dav-stage-", ".tmp", directory);
            files.add(file);
            return file;
        }
        @Override public void close() { for (File file : files) file.delete(); }
    }
}
