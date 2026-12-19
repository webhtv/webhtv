package com.fongmi.android.tv.webdav;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

public final class WebDavProtocolState {
    public static final int MAX_ITEMS = 24_000;
    public static final int MAX_VARIANTS = 16;
    public static final int MAX_ACTORS = 32;
    public static final long MAX_FILE = 512L * 1024 * 1024;
    public static final long MAX_DATA = 8L * 1024 * 1024;
    public static final long MAX_CAPTURE = 1024L * 1024 * 1024;
    public static final long MAX_STAGED_DATA = 32L * 1024 * 1024;
    public static final int HASH_SIZE = 32;
    public static final int MAX_INLINE = 8 * 1024;
    public static final int MAX_INLINE_TOTAL = 4 * 1024 * 1024;
    private static final int FORMAT = 0x44415602;
    private static final Pattern ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Map<String, WebDavModule> MODULES = new HashMap<>();
    static { for (WebDavModule module : WebDavModule.values()) MODULES.put(module.id(), module); }

    final SortedMap<String, Entry> entries = new TreeMap<>();
    long generation;

    public static final class Entry {
        public final WebDavModule module;
        public final List<Version> versions;
        public Entry(WebDavModule module, List<Version> versions) { this.module = module; this.versions = versions; }
    }

    public static final class Version {
        public final String id;
        public final SortedMap<String, Long> clock;
        public final String object;
        public final byte[] hash;
        public final long size, modifiedAt;
        public final boolean file;
        public final byte[] inline;

        public Version(String id, SortedMap<String, Long> clock, String object, byte[] hash, long size, long modifiedAt, boolean file) {
            this(id, clock, object, hash, size, modifiedAt, file, null);
        }

        public Version(String id, SortedMap<String, Long> clock, String object, byte[] hash, long size, long modifiedAt, boolean file, byte[] inline) {
            this.id = id; this.clock = clock; this.object = object; this.hash = hash;
            this.size = size; this.modifiedAt = modifiedAt; this.file = file; this.inline = inline;
        }

        public boolean deleted() { return object == null; }
        public Version withClock(SortedMap<String, Long> clock) {
            return new Version(newId(), clock, object, hash, size, modifiedAt, file, inline);
        }
    }

    public static String newId() { return UUID.randomUUID().toString(); }
    public static boolean isId(String value) { return value != null && ID.matcher(value).matches(); }

    public static boolean dominates(Map<String, Long> a, Map<String, Long> b) {
        boolean greater = a.size() > b.size();
        for (Map.Entry<String, Long> part : b.entrySet()) {
            long compare = a.getOrDefault(part.getKey(), 0L);
            if (compare < part.getValue()) return false;
            greater |= compare > part.getValue();
        }
        return greater;
    }

    public static SortedMap<String, Long> join(Collection<Version> versions) throws IOException {
        SortedMap<String, Long> clock = new TreeMap<>();
        for (Version v : versions) for (Map.Entry<String, Long> part : v.clock.entrySet()) {
            clock.merge(part.getKey(), part.getValue(), Math::max);
            bound(clock.size(), MAX_ACTORS, "causal actors");
        }
        return clock;
    }

    public static boolean sameContent(Version a, Version b) {
        return a.deleted() == b.deleted() && a.file == b.file && a.size == b.size && Arrays.equals(a.hash, b.hash);
    }

    public static boolean validKey(String key) {
        if (key == null || key.isEmpty() || key.length() > 8192) return false;
        for (int i = 0; i < key.length(); i++) if (Character.isISOControl(key.charAt(i))) return false;
        return true;
    }

    void write(OutputStream stream, WebDavCrypto.Check check) throws IOException {
        DataOutputStream out = new DataOutputStream(stream);
        out.writeInt(FORMAT);
        out.writeLong(generation);
        bound(entries.size(), MAX_ITEMS, "index entries");
        out.writeInt(entries.size());
        int inlineTotal = 0;
        for (Map.Entry<String, Entry> item : entries.entrySet()) {
            check.run();
            if (!WebDavModule.canonical(item.getKey(), item.getValue().module)) throw invalid();
            writeKey(out, item.getKey());
            out.writeUTF(item.getValue().module.id());
            List<Version> versions = item.getValue().versions;
            if (versions.isEmpty()) throw invalid();
            bound(versions.size(), MAX_VARIANTS, "conflict variants");
            out.writeInt(versions.size());
            for (Version version : versions) {
                check.run();
                writeVersion(out, version);
                out.writeByte(version.inline == null ? 0 : 1);
                if (version.inline != null) {
                    validateInline(version);
                    inlineTotal = bound(inlineTotal + version.inline.length, MAX_INLINE_TOTAL, "inline data");
                    out.writeInt(version.inline.length);
                    out.write(version.inline);
                }
            }
        }
    }

    static WebDavProtocolState read(InputStream stream, WebDavCrypto.Check check) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        if (in.readInt() != FORMAT) throw invalid();
        WebDavProtocolState state = new WebDavProtocolState();
        state.generation = in.readLong();
        if (state.generation <= 0) throw invalid();
        int n = bound(in.readInt(), MAX_ITEMS, "index entries");
        int inlineTotal = 0;
        Set<String> revisions = new HashSet<>();
        List<byte[]> allocated = new ArrayList<>();
        boolean complete = false;
        try {
            for (int i = 0; i < n; i++) {
                check.run();
                String key = readKey(in);
                WebDavModule module = readModule(in);
                if (!WebDavModule.canonical(key, module)) throw invalid();
                int count = bound(in.readInt(), MAX_VARIANTS, "conflict variants");
                if (count == 0 || module.recordLike() && count != 1) throw invalid();
                List<Version> versions = new ArrayList<>(count);
                for (int j = 0; j < count; j++) {
                    check.run();
                    Version next = readVersion(in);
                    int storage = in.readUnsignedByte();
                    if (storage == 1) {
                        int size = bound(in.readInt(), MAX_INLINE, "inline record");
                        if (next.deleted() || next.file || size != next.size) throw invalid();
                        inlineTotal = bound(inlineTotal + size, MAX_INLINE_TOTAL, "inline data");
                        byte[] data = new byte[size];
                        allocated.add(data);
                        try {
                            in.readFully(data);
                            next = new Version(next.id, next.clock, next.object, next.hash, next.size, next.modifiedAt, false, data);
                            validateInline(next);
                        } catch (IOException error) { Arrays.fill(data, (byte) 0); throw error; }
                    } else if (storage != 0) throw invalid();
                    if (!revisions.add(next.id)) throw invalid();
                    for (Version present : versions) {
                        if (sameContent(present, next)) throw invalid();
                    }
                    versions.add(next);
                }
                if (state.entries.put(key, new Entry(module, versions)) != null) throw invalid();
            }
            if (in.read() != -1) throw invalid();
            complete = true;
            return state;
        } finally {
            if (!complete) for (byte[] data : allocated) Arrays.fill(data, (byte) 0);
        }
    }

    public static int inlineSize(Collection<Version> versions) {
        int total = 0;
        for (Version version : versions) if (version.inline != null) total += version.inline.length;
        return total;
    }

    private static void validateInline(Version version) throws IOException {
        if (version.deleted() || version.file || version.inline.length != version.size || version.size > MAX_INLINE) throw invalid();
        try {
            if (!MessageDigest.isEqual(version.hash, MessageDigest.getInstance("SHA-256").digest(version.inline))) throw invalid();
        } catch (NoSuchAlgorithmException impossible) { throw new IOException(impossible); }
    }

    public static void writeVersion(DataOutputStream out, Version version) throws IOException {
        out.writeUTF(version.id);
        writeClock(out, version.clock);
        out.writeLong(version.modifiedAt);
        out.writeByte(version.deleted() ? 0 : version.file ? 2 : 1);
        if (!version.deleted()) {
            out.writeUTF(version.object);
            out.writeLong(version.size);
            out.write(version.hash);
        }
    }

    public static Version readVersion(DataInputStream in) throws IOException {
        String id = in.readUTF();
        if (!isId(id)) throw invalid();
        SortedMap<String, Long> clock = readClock(in);
        if (clock.isEmpty()) throw invalid();
        long time = in.readLong();
        int kind = in.readUnsignedByte();
        if (kind == 0) return new Version(id, clock, null, null, 0, time, false);
        if (kind != 1 && kind != 2) throw invalid();
        String object = in.readUTF();
        long size = in.readLong();
        if (!isId(object) || size < 0 || size > (kind == 1 ? MAX_DATA : MAX_FILE)) throw invalid();
        byte[] hash = new byte[HASH_SIZE];
        in.readFully(hash);
        return new Version(id, clock, object, hash, size, time, kind == 2);
    }

    public static void writeClock(DataOutputStream out, SortedMap<String, Long> clock) throws IOException {
        out.writeInt(bound(clock.size(), MAX_ACTORS, "causal actors"));
        for (Map.Entry<String, Long> part : clock.entrySet()) {
            out.writeUTF(part.getKey());
            out.writeLong(part.getValue());
        }
    }

    public static SortedMap<String, Long> readClock(DataInputStream in) throws IOException {
        int n = bound(in.readInt(), MAX_ACTORS, "causal actors");
        SortedMap<String, Long> clock = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            String actor = in.readUTF();
            long count = in.readLong();
            if (!isId(actor) || count <= 0 || clock.put(actor, count) != null) throw invalid();
        }
        return clock;
    }

    public static void writeKey(DataOutputStream out, String key) throws IOException {
        if (!validKey(key)) throw invalid();
        out.writeUTF(key);
    }

    public static String readKey(DataInputStream in) throws IOException {
        String key = in.readUTF();
        if (!validKey(key)) throw invalid();
        return key;
    }

    public static WebDavModule readModule(DataInputStream in) throws IOException {
        WebDavModule module = MODULES.get(in.readUTF());
        if (module == null) throw invalid();
        return module;
    }

    public static int bound(int value, int max, String what) throws IOException {
        if (value < 0 || value > max) throw new IOException("Sync limit exceeded: " + what);
        return value;
    }

    public static IOException invalid() { return new IOException("Invalid encrypted sync data"); }
}
