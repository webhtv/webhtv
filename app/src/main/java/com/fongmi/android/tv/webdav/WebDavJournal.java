package com.fongmi.android.tv.webdav;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

public final class WebDavJournal {
    private static final int FORMAT = 0x4a444101;
    static final int MAX_JOURNAL = 24 * 1024 * 1024;
    private final File path;
    private final String context;
    private final boolean encrypted;
    final Map<String, Baseline> baselines = new TreeMap<>();
    final EnumSet<WebDavModule> complete = EnumSet.noneOf(WebDavModule.class);
    long generation;
    byte[] manifestHash;
    String actor = newId();

    public static final class Baseline {
        public final WebDavModule module;
        public final Version version;
        public final String binding;
        public Baseline(WebDavModule module, Version version, String binding) {
            this.module = module;
            this.version = version.inline == null ? version : new Version(version.id, version.clock, version.object,
                    version.hash, version.size, version.modifiedAt, version.file);
            this.binding = binding;
        }
    }

    WebDavJournal(File directory, byte[] namespace, byte[] salt, String deviceId) throws Exception { this(directory, namespace, salt, deviceId, true); }

    WebDavJournal(File directory, byte[] namespace, byte[] salt, String deviceId, boolean encrypted) throws Exception {
        this.encrypted = encrypted;
        String endpoint = hex(namespace);
        String vault = hex(salt);
        String device = hex(MessageDigest.getInstance("SHA-256").digest(deviceId.getBytes(StandardCharsets.UTF_8)));
        context = "journal-v1:" + (encrypted ? "encrypted:" : "plain:") + endpoint + ':' + vault + ':' + device;
        path = new File(directory, "journal-" + endpoint + '-' + device + (encrypted ? ".enc" : ".plain"));
    }

    boolean exists() { return path.exists(); }

    byte[] readSalt() throws IOException {
        try (InputStream in = new FileInputStream(path)) { return WebDavCrypto.readSalt(in); }
    }

    void verify(long current, byte[] hash) throws IOException {
        if (current < generation || current == generation && generation != 0 && !Arrays.equals(manifestHash, hash))
            throw new IOException("Remote sync index moved backwards or changed unexpectedly");
    }

    void observed(long value, byte[] hash) {
        generation = value;
        manifestHash = hash;
    }

    void load(WebDavCrypto crypto, WebDavCrypto.Check check) throws Exception {
        if (!exists()) return;
        if (path.length() > WebDavCrypto.maxSealed(MAX_JOURNAL)) throw invalid();
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        try (InputStream encrypted = new BufferedInputStream(new FileInputStream(path))) {
            if (this.encrypted) crypto.open(context, encrypted, plain, MAX_JOURNAL, check);
            else WebDavPayloadCodec.open("journal", encrypted, plain, MAX_JOURNAL, check);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain.toByteArray()))) {
            if (in.readInt() != FORMAT) throw invalid();
            actor = in.readUTF();
            if (!isId(actor)) throw invalid();
            generation = in.readLong();
            if (generation < 0) throw invalid();
            if (generation != 0) {
                manifestHash = new byte[HASH_SIZE];
                in.readFully(manifestHash);
            }
            int count = bound(in.readInt(), WebDavModule.values().length, "journal modules");
            for (int i = 0; i < count; i++) if (!complete.add(readModule(in))) throw invalid();
            count = bound(in.readInt(), MAX_ITEMS, "journal entries");
            for (int i = 0; i < count; i++) {
                check.run();
                String key = readKey(in);
                Baseline row = new Baseline(readModule(in), readVersion(in), in.readUTF());
                if (!WebDavModule.canonical(key, row.module) || row.binding.length() > 4096 || baselines.put(key, row) != null) throw invalid();
            }
            if (in.read() != -1) throw invalid();
        }
    }

    void save(WebDavCrypto crypto, WebDavCrypto.Check check) throws Exception {
        LimitedBytes body = new LimitedBytes(MAX_JOURNAL);
        DataOutputStream out = new DataOutputStream(body);
        out.writeInt(FORMAT);
        out.writeUTF(actor);
        out.writeLong(generation);
        if (generation != 0) out.write(manifestHash);
        out.writeInt(complete.size());
        for (WebDavModule module : complete) out.writeUTF(module.id());
        out.writeInt(bound(baselines.size(), MAX_ITEMS, "journal entries"));
        for (Map.Entry<String, Baseline> row : baselines.entrySet()) {
            check.run();
            writeKey(out, row.getKey());
            out.writeUTF(row.getValue().module.id());
            writeVersion(out, row.getValue().version);
            if (row.getValue().binding.length() > 4096) throw invalid();
            out.writeUTF(row.getValue().binding);
        }
        File tmp = File.createTempFile("dav-journal-", ".tmp", path.getParentFile());
        try {
            try (FileOutputStream file = new FileOutputStream(tmp)) {
                BufferedOutputStream buffered = new BufferedOutputStream(file);
                if (encrypted) crypto.seal(context, body.input(), buffered, MAX_JOURNAL, check);
                else WebDavPayloadCodec.seal("journal", body.input(), buffered, MAX_JOURNAL, check);
                buffered.flush();
                file.getFD().sync();
            }
            check.run();
            // File.renameTo is an atomic same-directory replacement on Android (including API 24).
            if (!SyncCoordinator.replaceFile(tmp, path)) throw new IOException("Could not replace encrypted sync journal");
        } finally { tmp.delete(); }
    }

    public static String hex(byte[] data) {
        char[] out = new char[data.length * 2];
        char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < data.length; i++) {
            int v = data[i] & 255;
            out[2 * i] = digits[v >>> 4]; out[2 * i + 1] = digits[v & 15];
        }
        return new String(out);
    }

    static final class LimitedBytes extends OutputStream {
        private final Buffer bytes = new Buffer();
        private static final class Buffer extends ByteArrayOutputStream {
            InputStream input() { return new ByteArrayInputStream(buf, 0, count); }
            void clear() { Arrays.fill(buf, (byte) 0); reset(); }
        }
        private final int limit;
        LimitedBytes(int limit) { this.limit = limit; }
        @Override public void write(int b) throws IOException {
            if (bytes.size() >= limit) throw exceeded();
            bytes.write(b);
        }
        @Override public void write(byte[] data, int off, int n) throws IOException {
            if (n > limit - bytes.size()) throw exceeded();
            bytes.write(data, off, n);
        }
        byte[] bytes() { return bytes.toByteArray(); }
        InputStream input() { return bytes.input(); }
        void clear() { bytes.clear(); }
        private static IOException exceeded() { return new IOException("Encrypted sync metadata exceeds size limit"); }
    }
}
