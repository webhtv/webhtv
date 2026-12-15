package com.fongmi.android.tv.webdav;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.SecretKey;

import com.fongmi.android.tv.webdav.WebDavJournal.Baseline;

import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

final class SyncReplicaStore {
    private static final int FORMAT = 0x53525001;
    interface Key { SecretKey get() throws Exception; }

    private final File path;
    private final Key key;

    SyncReplicaStore(File directory, Key key) {
        path = new File(directory, "replica.enc");
        this.key = key;
    }

    File directory() { return path.getParentFile(); }

    static final class State {
        final String actor;
        long localSeq;
        final Map<String, Baseline> baselines = new TreeMap<>();
        final Map<String, List<Version>> frontiers = new TreeMap<>();
        final Set<WebDavModule> complete = EnumSet.noneOf(WebDavModule.class);
        byte[] historyDigest = new byte[0];
        private boolean changed;

        State(String actor) { this.actor = actor; }

        void acknowledge(String name, Baseline observed, List<Version> versions) throws IOException {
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

        Version operation(String name) {
            Baseline row = baselines.get(name);
            if (row == null) return null;
            for (Version v : frontiers.get(name)) if (v.id.equals(row.version.id)) return v;
            return null;
        }

        void history(Map<String, WebDavJsonMaster.HistoryDeletion> events) throws Exception {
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

    State load(String initialActor, WebDavCrypto.Check check) throws Exception {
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

    void save(State state, WebDavCrypto.Check check) throws Exception {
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
            if (!temp.renameTo(path)) throw new IOException("Cannot commit sync replica");
            state.changed = false;
            state.localSeq = seq;
        } finally { temp.delete(); }
    }
}
