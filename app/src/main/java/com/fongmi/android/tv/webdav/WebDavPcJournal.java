package com.fongmi.android.tv.webdav;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class WebDavPcJournal {
    private static final int LEGACY_MAGIC = 0x57504331; // WPC1 had no native intent provenance.
    private static final int MAGIC = 0x57504332;
    private static final int DOCUMENT_LIMIT = WebDavPcSyncCodec.MAX_DOCUMENT_BYTES;
    private static final int BINDINGS_LIMIT = 8 * 1024 * 1024;
    private static final int BINDING_COUNT_LIMIT = 100_000;
    private final File path;

    record State(WebDavPcSyncDocument remote, WebDavPcSyncDocument local, WebDavPcSyncDocument authoredDeletes,
                 Map<String, String> bindings) {
        State {
            bindings = Map.copyOf(bindings);
        }
    }

    WebDavPcJournal(File directory) { path = new File(directory, "pc-journal-v1.bin"); }

    State load(WebDavCrypto.Check check) throws IOException {
        check.run();
        WebDavPcSyncDocument empty = WebDavPcSyncDocument.empty();
        if (!path.exists()) return new State(empty, empty, empty, Map.of());
        if (path.length() > 20L + 3L * DOCUMENT_LIMIT + BINDINGS_LIMIT) throw invalid();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(path)))) {
            int version = in.readInt();
            if (version != MAGIC && version != LEGACY_MAGIC) throw invalid();
            WebDavPcSyncDocument remote = WebDavPcSyncCodec.decode(readBytes(in, DOCUMENT_LIMIT));
            check.run();
            WebDavPcSyncDocument local = WebDavPcSyncCodec.decode(readBytes(in, DOCUMENT_LIMIT));
            check.run();
            WebDavPcSyncDocument authored = version == MAGIC ? WebDavPcSyncCodec.decode(readBytes(in, DOCUMENT_LIMIT)) : empty;
            int count = in.readInt();
            if (count < 0 || count > BINDING_COUNT_LIMIT) throw invalid();
            Map<String, String> bindings = new HashMap<>();
            int budget = BINDINGS_LIMIT - count * 8;
            for (int i = 0; i < count; i++) {
                check.run();
                byte[] key = readBytes(in, budget);
                budget -= key.length;
                byte[] value = readBytes(in, budget);
                budget -= value.length;
                if (bindings.put(utf8(key), utf8(value)) != null) throw invalid();
            }
            if (in.read() != -1) throw invalid();
            return new State(remote, local, authored, bindings);
        }
    }

    void save(State state, WebDavCrypto.Check check) throws IOException {
        check.run();
        File directory = path.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw invalid();
        File temp = File.createTempFile("pc-journal-", ".tmp", directory);
        try {
            try (FileOutputStream file = new FileOutputStream(temp);
                 DataOutputStream out = new DataOutputStream(new BufferedOutputStream(file))) {
                out.writeInt(MAGIC);
                writeBytes(out, WebDavPcSyncCodec.encode(state.remote));
                check.run();
                writeBytes(out, WebDavPcSyncCodec.encode(state.local));
                check.run();
                writeBytes(out, WebDavPcSyncCodec.encode(state.authoredDeletes));
                int count = state.bindings.size();
                if (count > BINDING_COUNT_LIMIT) throw invalid();
                out.writeInt(count);
                int budget = BINDINGS_LIMIT - count * 8;
                for (var entry : state.bindings.entrySet()) {
                    check.run();
                    byte[] key = entry.getKey().getBytes(StandardCharsets.UTF_8);
                    byte[] value = entry.getValue().getBytes(StandardCharsets.UTF_8);
                    if (key.length > budget || value.length > budget - key.length) throw invalid();
                    budget -= key.length + value.length;
                    writeBytes(out, key);
                    writeBytes(out, value);
                }
                out.flush();
                file.getFD().sync();
            }
            check.run();
            // Same-directory rename atomically replaces the journal on Android, including API 24.
            if (!temp.renameTo(path)) throw invalid();
        } finally {
            temp.delete();
        }
    }

    private static byte[] readBytes(DataInputStream in, int limit) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > limit) throw invalid();
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        return bytes;
    }

    private static void writeBytes(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String utf8(byte[] bytes) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    private static IOException invalid() { return new IOException("PC journal unavailable"); }
}
