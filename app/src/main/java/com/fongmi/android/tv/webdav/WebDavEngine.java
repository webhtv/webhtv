package com.fongmi.android.tv.webdav;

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
    private static final String INDEX_CONTEXT = "manifest-v2";
    private static final int MAX_ATTEMPTS = 4;
    private static final long RUN_NANOS = TimeUnit.MINUTES.toNanos(20);
    private final File directory;
    private final WebDavAdapter adapter;
    private final WebDavTransport transport;
    private final char[] passphrase;
    private final String deviceId;
    private Map<String, Ticket> tickets = Collections.emptyMap();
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
            Map<String, WebDavConflict.Choice> choices = new TreeMap<>(Objects.requireNonNull(resolutions));
            Map<String, Ticket> expected = tickets;
            tickets = Collections.emptyMap();
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw new IOException("Cannot create private sync state directory");
            try (RandomAccessFile guard = new RandomAccessFile(new File(directory, ".sync-lock"), "rw");
                 FileLock lock = guard.getChannel().tryLock()) {
                if (lock == null) throw new IOException("Another sync run is active");
                clearAbandonedStages();
                return execute(selected, choices, expected, rebuild, commit).withTransfers(transport.uploadedFiles(), transport.downloadedFiles());
            } catch (OverlappingFileLockException e) { throw new IOException("Another sync run is active"); }
        } finally {
            for (byte[] data : inlineBuffers) Arrays.fill(data, (byte) 0);
            inlineBuffers.clear();
            if (canceled && cachedCrypto != null) {
                cachedCrypto.clear(); cachedCrypto = null; cachedSalt = null;
            }
        }
    }

    private WebDavRunResult execute(Set<WebDavModule> selected, Map<String, WebDavConflict.Choice> choices,
            Map<String, Ticket> expected, boolean rebuild, RecoveryCommit commit) throws Exception {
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
        if (rebuild) {
            if (!initialized || journal.generation != rebuildGeneration || !Arrays.equals(journal.manifestHash, rebuildHash)) throw refresh();
            WebDavJournal previous = journal;
            journal = new WebDavJournal(directory, namespace, salt, deviceId, transport.encrypted());
            journal.generation = previous.generation;
            journal.manifestHash = previous.manifestHash.clone();
            journal.actor = newId();
            remote = new WebDavProtocolState();
            remote.generation = journal.generation;
        } else {
            if (fetched.bytes == null && journal.generation > 0) {
                rebuildModules = EnumSet.copyOf(selected);
                rebuildGeneration = journal.generation;
                rebuildHash = journal.manifestHash.clone();
                throw new WebDavDiagnostic.Failure(new WebDavDiagnostic(WebDavDiagnostic.Stage.READ_INDEX,
                        WebDavDiagnostic.Reason.MISSING_INDEX, 404, WebDavDiagnostic.Etag.NOT_CHECKED));
            }
            remote = verify(fetched, journal, crypto);
        }
        WebDavSnapshot initial = adapter.capture(selected);
        Map<String, Local> local = inspect(initial, selected);
        check();
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            check();
            if (attempt != 0) {
                fetched = transport.fetch(this::check);
                if (rebuild && fetched.bytes != null) throw refresh();
                if (transport.encrypted() && fetched.bytes != null && !Arrays.equals(salt, salt(fetched.bytes))) {
                    if (journal.generation != 0 || !choices.isEmpty()) throw new IOException("Remote encryption vault changed during sync");
                    // A simultaneous first writer established a different salt. No local item was acknowledged yet.
                    salt = salt(fetched.bytes);
                    crypto = crypto(salt);
                    WebDavJournal replacement = new WebDavJournal(directory, namespace, salt, deviceId, transport.encrypted());
                    replacement.actor = journal.actor;
                    journal = replacement;
                    initialized = false;
                }
                if (!rebuild) remote = verify(fetched, journal, crypto);
            }
            if (!validChoices(choices, expected, initial, local, remote)) {
                return new WebDavRunResult(false, 0, 0, 0, Collections.emptyList(), initial.warnings,
                        "Conflict versions changed. Sync again to refresh conflicts.");
            }
            Plan plan = plan(selected, choices, expected, initial, local, remote, journal);
            if (rebuild) plan.changed = true;
            byte[] accepted = fetched.bytes;
            if (plan.changed) {
                if (remote.generation == Long.MAX_VALUE) throw new IOException("Sync index generation limit exceeded");
                plan.state.generation = remote.generation + 1;
                accepted = sealIndex(plan.state, crypto);
            }
            try (Stages stages = new Stages(directory)) {
                Map<String, WebDavItem> upserts = stageDownloads(plan, local, crypto, stages);
                Set<String> deletes = deletes(plan, local);
                if (plan.changed) {
                    if (!initialized) {
                        journal.save(crypto, this::check);
                        initialized = true;
                    }
                    upload(plan, crypto, stages);
                    verifyHistoryPublication(initial, local, plan, journal);
                    if (!transport.publish(accepted, fetched.etag, this::check)) continue;
                }
                WebDavTransport.Fetched confirmation = transport.fetch(this::check);
                if (!Arrays.equals(accepted, confirmation.bytes) || !plan.changed && !Objects.equals(fetched.etag, confirmation.etag)) continue;
                check();
                return applyAndAcknowledge(selected, initial, local, plan, journal, crypto, accepted, upserts, deletes, rebuild, commit);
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

    private WebDavProtocolState verify(WebDavTransport.Fetched fetched, WebDavJournal journal, WebDavCrypto crypto) throws Exception {
        if (fetched.bytes == null) {
            journal.verify(0, null);
            return new WebDavProtocolState();
        }
        WebDavJournal.LimitedBytes plain = new WebDavJournal.LimitedBytes(WebDavTransport.MAX_MANIFEST);
        try {
            if (transport.encrypted()) crypto.open(INDEX_CONTEXT, new ByteArrayInputStream(fetched.bytes), plain, WebDavTransport.MAX_MANIFEST, this::check);
            else {
                byte[] payload = null;
                try {
                    payload = WebDavPayloadCodec.openPlainManifest(fetched.bytes, WebDavTransport.MAX_MANIFEST);
                    plain.write(payload);
                } catch (IOException malformed) {
                    throw new WebDavDiagnostic.Failure(new WebDavDiagnostic(WebDavDiagnostic.Stage.READ_INDEX,
                            WebDavDiagnostic.Reason.FORMAT, 0, WebDavDiagnostic.Etag.NOT_CHECKED));
                } finally { if (payload != null) Arrays.fill(payload, (byte) 0); }
            }
            WebDavProtocolState state = WebDavProtocolState.read(plain.input(), this::check);
            for (Entry entry : state.entries.values()) for (Version version : entry.versions)
                if (version.inline != null) inlineBuffers.add(version.inline);
            journal.verify(state.generation, sha256().digest(fetched.bytes));
            return state;
        } finally { plain.clear(); }
    }

    private byte[] sealIndex(WebDavProtocolState state, WebDavCrypto crypto) throws Exception {
        WebDavJournal.LimitedBytes plain = new WebDavJournal.LimitedBytes(WebDavTransport.MAX_MANIFEST);
        try {
            state.write(plain, this::check);
            if (!transport.encrypted()) {
                byte[] payload = plain.bytes();
                try { return WebDavPayloadCodec.plainManifest(payload, WebDavTransport.MAX_MANIFEST); }
                finally { Arrays.fill(payload, (byte) 0); }
            }
            WebDavJournal.LimitedBytes encrypted = new WebDavJournal.LimitedBytes((int) WebDavCrypto.maxSealed(WebDavTransport.MAX_MANIFEST));
            crypto.seal(INDEX_CONTEXT, plain.input(), encrypted, WebDavTransport.MAX_MANIFEST, this::check);
            return encrypted.bytes();
        } finally { plain.clear(); }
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

    private static final class Ticket {
        final String localId, remoteId, localStamp;
        final Set<String> variants;
        Ticket(Version ours, Version theirs, Local local, List<Version> versions) {
            localId = ours.id; remoteId = theirs.id; localStamp = stamp(local);
            variants = ids(versions);
        }
    }

    private static String stamp(Local local) { return local == null ? "absent" : local.stamp(); }

    private static Set<String> ids(List<Version> versions) {
        Set<String> ids = new HashSet<>();
        for (Version version : versions) ids.add(version.id);
        return ids;
    }

    private boolean validChoices(Map<String, WebDavConflict.Choice> choices, Map<String, Ticket> expected,
            WebDavSnapshot snapshot, Map<String, Local> local, WebDavProtocolState state) {
        for (Map.Entry<String, WebDavConflict.Choice> choice : choices.entrySet()) {
            Ticket ticket = expected.get(choice.getKey());
            Entry row = state.entries.get(choice.getKey());
            if (choice.getValue() == null || ticket == null || row == null || !WebDavModule.enables(choice.getKey(), row.module, snapshot.completeModules)
                    || !ticket.localStamp.equals(stamp(local.get(choice.getKey()))) || !ticket.variants.equals(ids(row.versions))) return false;
        }
        return true;
    }

    private static final class Plan {
        final WebDavProtocolState state = new WebDavProtocolState();
        final Map<String, Version> desired = new TreeMap<>();
        final Map<String, Local> uploads = new TreeMap<>();
        final Map<String, Baseline> acknowledgements = new TreeMap<>();
        final Map<String, Ticket> tickets = new TreeMap<>();
        final Set<String> historyChanges = new HashSet<>();
        final List<WebDavConflict> conflicts = new ArrayList<>();
        final LinkedHashSet<String> warnings = new LinkedHashSet<>();
        boolean changed;
        int published;
    }

    private Plan plan(Set<WebDavModule> selected, Map<String, WebDavConflict.Choice> choices, Map<String, Ticket> expected,
            WebDavSnapshot initial, Map<String, Local> local, WebDavProtocolState remote, WebDavJournal journal) throws Exception {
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
            WebDavModule module = here != null ? here.item.module : there != null ? there.module : previous.module;
            boolean partial = initial.partialHistory.contains(key);
            if (!initial.canRead(key, module)) continue;
            if (there != null && there.module != module || previous != null && previous.module != module)
                throw new IOException("A sync item changed module ownership");
            List<Version> versions = there == null ? new ArrayList<>() : new ArrayList<>(there.versions);
            if (partial && (here == null || there != null && (versions.size() != 1 || versions.get(0).deleted()))) continue;
            Version base = previous == null ? null : previous.version;
            boolean localEdit = here != null && (base == null || !here.matches(base));
            if (here != null && matchesAny(here, versions)) localEdit = false;
            boolean localDelete = here == null && base != null && !base.deleted()
                    && WebDavModule.enables(key, module, journal.complete) && !previous.binding.isEmpty() && initial.activeBindings.contains(previous.binding);
            if (here == null && base != null && !base.deleted() && !localDelete && there != null && !allDeleted(versions))
                plan.warnings.add("A missing item had no continuous verified source; no deletion was inferred");
            Version candidate = null;
            if (choices.containsKey(key)) {
                Ticket ticket = expected.get(key);
                Version ours = version(versions, ticket.localId), theirs = version(versions, ticket.remoteId);
                Version winner = choices.get(key) == WebDavConflict.Choice.LOCAL ? ours : theirs;
                SortedMap<String, Long> context = nextClock(Arrays.asList(ours, theirs), versions, journal.actor);
                versions.remove(ours); versions.remove(theirs);
                versions.add(winner.withClock(context));
            } else if (localEdit || localDelete && !allDeleted(versions)) {
                SortedMap<String, Long> clock = nextClock(base == null ? Collections.emptyList() : Collections.singletonList(base), versions, journal.actor);
                candidate = here == null ? new Version(newId(), clock, null, null, 0, System.currentTimeMillis(), false)
                        : new Version(newId(), clock, newId(), here.hash, here.size, here.item.modifiedAt, here.item.file != null);
                if (base != null) versions.removeIf(v -> v.id.equals(base.id));
                versions.add(candidate);
            }
            if (versions.isEmpty()) continue;
            if (module.recordLike() && versions.size() > 1) {
                List<Version> frontier = recordFrontier(versions);
                Version winner = Collections.max(frontier, WebDavEngine::compareRecords);
                versions = new ArrayList<>(Collections.singletonList(frontier.size() == 1 ? winner : winner.withClock(join(frontier))));
            } else if (versions.size() > 1) {
                versions = causalFrontier(versions);
                variantsWithEqualContent(versions);
            }
            versions.sort(Comparator.comparing(v -> v.id));
            bound(versions.size(), MAX_VARIANTS, "conflict variants");
            if (there == null || !ids(there.versions).equals(ids(versions))) {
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
                        if (candidate.object.equals(version.object))
                            versions.set(i, new Version(version.id, version.clock, version.object, version.hash,
                                    version.size, version.modifiedAt, false, data));
                    }
                    inlineTotal += data.length;
                }
                plan.state.entries.put(key, new Entry(module, versions));
                if (module == WebDavModule.HISTORY) plan.historyChanges.add(key);
                if (candidate != null && containsObject(versions, candidate.object)) {
                    plan.published++;
                    if (here != null) {
                        for (Version version : versions) if (candidate.object.equals(version.object) && version.inline == null)
                            plan.uploads.put(candidate.object, here);
                    }
                } else if (choices.containsKey(key)) plan.published++;
            }
            String binding = here != null ? here.item.binding : previous != null ? previous.binding : "";
            if (versions.size() == 1) {
                Version target = versions.get(0);
                plan.desired.put(key, target);
                plan.acknowledgements.put(key, new Baseline(module, target, binding));
            } else {
                Version ours = pickLocal(versions, here, base);
                Version theirs = versions.get(0) == ours ? versions.get(1) : versions.get(0);
                boolean localMatches = here != null ? here.matches(ours)
                        : ours.deleted() && (localDelete || base != null && base.deleted());
                if (localMatches)
                    plan.acknowledgements.put(key, new Baseline(module, ours, binding));
                Ticket ticket = new Ticket(ours, theirs, here, versions);
                plan.tickets.put(key, ticket);
                plan.conflicts.add(new WebDavConflict(key, module, ours.id, theirs.id,
                        "Concurrent versions kept; choose which to retain" + (versions.size() > 2 ? " (more versions remain)" : ""),
                        localMatches, ours.modifiedAt, theirs.modifiedAt, ours.deleted(), theirs.deleted()));
            }
        }
        bound(plan.state.entries.size(), MAX_ITEMS, "index entries");
        return plan;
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

    private static boolean matchesAny(Local local, List<Version> versions) {
        for (Version version : versions) if (local.matches(version)) return true;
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

    private static Version version(List<Version> versions, String id) throws IOException {
        for (Version v : versions) if (id.equals(v.id)) return v;
        throw invalid();
    }

    private static Version pickLocal(List<Version> versions, Local local, Version base) {
        if (local != null) for (Version v : versions) if (local.matches(v)) return v;
        if (local == null && base != null) for (Version v : versions) if (v.deleted()) return v;
        return versions.get(0);
    }

    private static List<Version> recordFrontier(List<Version> versions) {
        List<Version> frontier = new ArrayList<>();
        for (Version candidate : versions) {
            boolean superseded = false;
            for (Version other : versions) if (dominates(other.clock, candidate.clock)) { superseded = true; break; }
            if (!superseded) frontier.add(candidate);
        }
        return frontier;
    }

    private static int compareRecords(Version a, Version b) {
        int result = Boolean.compare(a.deleted(), b.deleted());
        if (result != 0) return result;
        result = Long.compare(a.modifiedAt, b.modifiedAt);
        if (result != 0 || a.deleted()) return result;
        for (int i = 0; i < HASH_SIZE; i++) {
            result = Integer.compare(a.hash[i] & 255, b.hash[i] & 255);
            if (result != 0) return result;
        }
        result = Boolean.compare(a.file, b.file);
        return result == 0 ? Long.compare(a.size, b.size) : result;
    }

    private static void variantsWithEqualContent(List<Version> versions) throws IOException {
        for (int i = 0; i < versions.size(); i++) {
            Version first = versions.get(i);
            List<Version> matching = new ArrayList<>();
            matching.add(first);
            for (int j = versions.size() - 1; j > i; j--) if (sameContent(first, versions.get(j))) matching.add(versions.remove(j));
            if (matching.size() > 1) versions.set(i, first.withClock(join(matching)));
        }
    }

    private Map<String, WebDavItem> stageDownloads(Plan plan, Map<String, Local> local, WebDavCrypto crypto, Stages stages) throws Exception {
        Map<String, WebDavItem> upserts = new TreeMap<>();
        long total = 0, memory = 0;
        for (Map.Entry<String, Version> row : plan.desired.entrySet()) {
            check();
            String key = row.getKey();
            Version v = row.getValue();
            Local current = local.get(key);
            if (v.deleted() || current != null && current.matches(v)) continue;
            if ((total += v.size) > MAX_CAPTURE || !v.file && (memory += v.size) > MAX_STAGED_DATA)
                throw new IOException("Downloaded sync payload exceeds size limit");
            Baseline target = plan.acknowledgements.get(key);
            if (v.inline != null) {
                upserts.put(key, new WebDavItem(key, target.module, v.inline, v.modifiedAt, target.binding));
                continue;
            }
            File ciphertext = stages.file();
            transport.getObject(v.object, ciphertext, transport.encrypted() ? WebDavCrypto.maxSealed(v.size) : v.size, this::check);
            MessageDigest digest = sha256();
            WebDavItem item;
            try (InputStream in = new BufferedInputStream(new FileInputStream(ciphertext))) {
                if (v.file) {
                    File plain = stages.file();
                    try (OutputStream out = new DigestOutputStream(new BufferedOutputStream(new FileOutputStream(plain)), digest)) {
                        if (transport.encrypted()) crypto.open("object-v1:" + v.object, in, out, v.size, this::check);
                        else WebDavPayloadCodec.open("object-v1:" + v.object, in, out, v.size, this::check);
                    }
                    if (plain.length() != v.size) throw invalid();
                    item = new WebDavItem(key, target.module, plain, v.modifiedAt, target.binding);
                } else {
                    ByteArrayOutputStream out = new ByteArrayOutputStream((int) v.size);
                    if (transport.encrypted()) crypto.open("object-v1:" + v.object, in, new DigestOutputStream(out, digest), v.size, this::check);
                    else WebDavPayloadCodec.open("object-v1:" + v.object, in, new DigestOutputStream(out, digest), v.size, this::check);
                    if (out.size() != v.size) throw invalid();
                    item = new WebDavItem(key, target.module, out.toByteArray(), v.modifiedAt, target.binding);
                }
            } finally { ciphertext.delete(); }
            if (!Arrays.equals(v.hash, digest.digest())) throw invalid();
            upserts.put(key, item);
        }
        return upserts;
    }

    private static Set<String> deletes(Plan plan, Map<String, Local> local) {
        Set<String> deletes = new TreeSet<>();
        for (Map.Entry<String, Version> row : plan.desired.entrySet()) if (row.getValue().deleted() && local.containsKey(row.getKey())) deletes.add(row.getKey());
        return deletes;
    }

    private void upload(Plan plan, WebDavCrypto crypto, Stages stages) throws Exception {
        for (Map.Entry<String, Local> row : plan.uploads.entrySet()) {
            check();
            File ciphertext = stages.file();
            Local value = row.getValue();
            MessageDigest digest = sha256();
            try {
                try (InputStream input = new DigestInputStream(value.item.file == null ? new ByteArrayInputStream(value.item.data)
                        : new BufferedInputStream(new FileInputStream(value.item.file)), digest);
                     OutputStream output = new BufferedOutputStream(new FileOutputStream(ciphertext))) {
                    if (transport.encrypted()) crypto.seal("object-v1:" + row.getKey(), input, output, value.size, this::check);
                    else WebDavPayloadCodec.seal("object-v1:" + row.getKey(), input, output, value.size, this::check);
                }
                if (!Arrays.equals(value.hash, digest.digest()) || ciphertext.length() != (transport.encrypted() ? WebDavCrypto.maxSealed(value.size) : value.size))
                    throw new IOException("Local sync payload changed before upload");
                transport.putObject(row.getKey(), ciphertext, this::check);
            } finally { ciphertext.delete(); }
        }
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

    private void verifyHistoryPublication(WebDavSnapshot initial, Map<String, Local> local, Plan plan, WebDavJournal journal) throws Exception {
        if (plan.historyChanges.isEmpty()) return;
        Set<WebDavModule> scope = Collections.singleton(WebDavModule.HISTORY);
        WebDavSnapshot current = adapter.capture(scope);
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
        tickets = plan.tickets;
        List<String> warnings = new ArrayList<>(plan.warnings);
        boolean success = warnings.isEmpty() && plan.conflicts.isEmpty();
        if (!rebuild) journal.save(crypto, this::check);
        else if (success) commit.run(() -> journal.save(crypto, this::check));
        return new WebDavRunResult(success, plan.published, downloaded, deleted, plan.conflicts, warnings,
                success ? "WebDAV sync complete" : !plan.conflicts.isEmpty() ? "WebDAV sync has conflicts" : "WebDAV sync completed with warnings");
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
