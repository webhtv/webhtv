package com.fongmi.android.tv.webdav;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.SecretKey;

import com.fongmi.android.tv.webdav.WebDavJournal.Baseline;

import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

public final class SyncReplicaStore {
    private static final int FORMAT = 0x53525001;
    public interface Key { SecretKey get() throws Exception; }

    private final File path;
    private final Key key;
    private final File payloadObjectsDir;
    private final java.util.function.BiPredicate<String, WebDavModule> cacheAllowed;

    public SyncReplicaStore(File directory, Key key) {
        this(directory, key, null);
    }

    public SyncReplicaStore(File directory, Key key, File payloadObjectsDir) {
        this(directory, key, payloadObjectsDir, (name, module) -> true);
    }

    public SyncReplicaStore(File directory, Key key, File payloadObjectsDir,
            java.util.function.BiPredicate<String, WebDavModule> cacheAllowed) {
        this.cacheAllowed = Objects.requireNonNull(cacheAllowed);
        path = new File(directory, "replica.enc");
        this.key = key;
        this.payloadObjectsDir = payloadObjectsDir;
    }

    public File directory() { return path.getParentFile(); }

    public boolean needsPayload(String name, WebDavModule module, byte[] hash, long size) {
        if (payloadObjectsDir == null || !cacheAllowed.test(name, module) || hash == null || hash.length != HASH_SIZE) return false;
        try {
            return !verified(new File(payloadObjectsDir, WebDavJournal.hex(hash) + ".obj"), hash, size);
        } catch (IOException unavailable) { return false; }
    }

    public void remember(String name, WebDavModule module, byte[] hash, byte[] data, File staged) {
        if (payloadObjectsDir == null || !cacheAllowed.test(name, module)) return;
        try { cacheVerifiedPayload(hash, data, staged); }
        catch (IOException unavailable) { /* A missing relay object is withheld from the mesh index. */ }
    }

    public void cacheVerifiedPayload(byte[] hash, byte[] inlineBytes, File stagedFile) throws IOException {
        if (payloadObjectsDir == null || hash == null || hash.length != HASH_SIZE) return;
        if (inlineBytes == null && (stagedFile == null || !stagedFile.isFile())) return;
        if (!payloadObjectsDir.isDirectory() && !payloadObjectsDir.mkdirs() && !payloadObjectsDir.isDirectory()) return;
        File target = new File(payloadObjectsDir, WebDavJournal.hex(hash) + ".obj");
        long expectedSize = inlineBytes != null ? inlineBytes.length : stagedFile.length();
        if (verified(target, hash, expectedSize)) return;
        File tmp = File.createTempFile("cache-", ".tmp", payloadObjectsDir);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                if (inlineBytes != null) {
                    out.write(inlineBytes);
                } else {
                    try (FileInputStream in = new FileInputStream(stagedFile)) {
                        byte[] buf = new byte[32 * 1024];
                        int n;
                        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    }
                }
                out.getFD().sync();
            }
            if (!verified(tmp, hash, expectedSize)) throw new IOException("Invalid relay payload");
            if (!SyncCoordinator.replaceFile(tmp, target)) throw new IOException("Cannot commit relay payload");
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    private static boolean verified(File file, byte[] hash, long size) throws IOException {
        if (!file.isFile() || file.length() != size) return false;
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            return WebDavJournal.hex(hash).equals(WebDavFileIO.copy(in, null));
        }
    }

    public static final class State {
        public final String actor;
        public long localSeq;
        public final Map<String, Baseline> baselines = new TreeMap<>();
        public final Map<String, List<Version>> frontiers = new TreeMap<>();
        public final Set<WebDavModule> complete = EnumSet.noneOf(WebDavModule.class);
        public byte[] historyDigest = new byte[0];
        private boolean changed;

        public State(String actor) { this.actor = actor; }

        public void acknowledge(String name, Baseline observed, List<Version> versions) throws IOException {
            List<Version> prior = frontiers.get(name);
            List<Version> merged = new ArrayList<>(versions);
            if (prior != null && !observed.module.recordLike()) {
                for (Version version : prior) merged = SyncMergeKernel.merge(merged, version);
            }
            if (merged.stream().noneMatch(v -> v.id.equals(observed.version.id))) throw invalid();
            merged.sort(Comparator.comparing(v -> v.id));
            bound(merged.size(), MAX_VARIANTS, "replica frontier");
            Baseline old = baselines.put(name, observed);
            frontiers.put(name, merged);
            if (old == null || prior == null || !old.version.id.equals(observed.version.id) || !old.version.clock.equals(observed.version.clock)
                    || prior.size() != merged.size()) changed = true;
            else for (int i = 0; i < prior.size(); i++) if (!prior.get(i).id.equals(merged.get(i).id)) changed = true;
        }

        public Version operation(String name) {
            Baseline row = baselines.get(name);
            if (row == null) return null;
            for (Version v : frontiers.get(name)) if (v.id.equals(row.version.id)) return v;
            return null;
        }

        public void history(Map<String, WebDavJsonMaster.HistoryDeletion> events) throws Exception {
            // Bodies already live in Room. Only the set of observed event IDs affects the change sequence.
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String id : new TreeSet<>(events.keySet())) {
                if (!isId(id)) throw invalid();
                digest.update(id.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            byte[] next = digest.digest();
            if (!Arrays.equals(historyDigest, next)) changed = true;
            historyDigest = next;
        }
    }

    public State load(String initialActor, WebDavCrypto.Check check) throws Exception {
        if (!path.exists()) { if (!isId(initialActor)) throw invalid(); return new State(initialActor); }
        if (path.length() > WebDavJournal.MAX_JOURNAL + 32L) throw invalid();
        byte[] sealed = new byte[(int) path.length()];
        try (DataInputStream file = new DataInputStream(new BufferedInputStream(new FileInputStream(path)))) {
            file.readFully(sealed);
            if (file.read() != -1) throw invalid();
        }
        byte[] bytes = WebDavCredentialStore.open(sealed, key.get());
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != FORMAT) throw invalid();
            State state = new State(in.readUTF());
            state.localSeq = in.readLong();
            if (!isId(state.actor) || state.localSeq < 0) throw invalid();
            if (in.readBoolean()) {
                state.historyDigest = new byte[HASH_SIZE];
                in.readFully(state.historyDigest);
            }
            int count = bound(in.readInt(), WebDavModule.values().length, "replica modules");
            for (int i = 0; i < count; i++) if (!state.complete.add(readModule(in))) throw invalid();
            count = bound(in.readInt(), MAX_ITEMS, "replica items");
            for (int i = 0; i < count; i++) {
                check.run();
                String name = readKey(in);
                WebDavModule module = readModule(in);
                String binding = in.readUTF(), winner = in.readUTF();
                SortedMap<String, Long> observed = readClock(in);
                int n = bound(in.readInt(), MAX_VARIANTS, "replica frontier");
                if (!WebDavModule.canonical(name, module) || binding.length() > 4096 || observed.isEmpty()
                        || state.frontiers.containsKey(name) || module.recordLike() && n != 1) throw invalid();
                List<Version> versions = new ArrayList<>(n);
                for (int k = 0; k < n; k++) {
                    Version v = readVersion(in);
                    versions.add(v);
                    if (v.id.equals(winner)) state.baselines.put(name, new Baseline(module,
                            new Version(winner, observed, v.object, v.hash, v.size, v.modifiedAt, v.file), binding));
                }
                if (!state.baselines.containsKey(name)) throw invalid();
                state.frontiers.put(name, versions);
            }
            if (in.read() != -1) throw invalid();
            return state;
        } finally { Arrays.fill(bytes, (byte) 0); }
    }

    public void save(State state, WebDavCrypto.Check check) throws Exception {
        if (!isId(state.actor) || state.changed && state.localSeq == Long.MAX_VALUE) throw invalid();
        long seq = state.changed ? state.localSeq + 1 : state.localSeq;
        WebDavJournal.LimitedBytes buffer = new WebDavJournal.LimitedBytes(WebDavJournal.MAX_JOURNAL);
        byte[] plain;
        try (DataOutputStream out = new DataOutputStream(buffer)) {
            out.writeInt(FORMAT);
            out.writeUTF(state.actor);
            out.writeLong(seq);
            out.writeBoolean(state.historyDigest.length != 0);
            out.write(state.historyDigest);
            out.writeInt(state.complete.size());
            for (WebDavModule module : state.complete) out.writeUTF(module.id());
            out.writeInt(bound(state.baselines.size(), MAX_ITEMS, "replica items"));
            for (Map.Entry<String, Baseline> entry : state.baselines.entrySet()) {
                check.run();
                String name = entry.getKey();
                Baseline row = entry.getValue();
                if (state.operation(name) == null || row.binding.length() > 4096) throw invalid();
                writeKey(out, name);
                out.writeUTF(row.module.id());
                out.writeUTF(row.binding);
                out.writeUTF(row.version.id);
                writeClock(out, row.version.clock);
                List<Version> versions = state.frontiers.get(name);
                out.writeInt(bound(versions.size(), MAX_VARIANTS, "replica frontier"));
                for (Version v : versions) writeVersion(out, v);
            }
            plain = buffer.bytes();
        } finally { buffer.clear(); }
        byte[] sealed;
        try { sealed = WebDavCredentialStore.seal(plain, key.get()); }
        finally { Arrays.fill(plain, (byte) 0); }
        File dir = directory();
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Cannot create private sync state directory");
        File temp = File.createTempFile("replica-", ".tmp", dir);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(sealed);
                out.getFD().sync();
            }
            check.run();
            if (!SyncCoordinator.replaceFile(temp, path)) throw new IOException("Cannot commit sync replica");
            state.changed = false;
            state.localSeq = seq;
        } finally { temp.delete(); }
    }
}
