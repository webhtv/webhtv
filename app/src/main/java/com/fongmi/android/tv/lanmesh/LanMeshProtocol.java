package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavJsonMaster;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_ACTORS;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_DATA;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_FILE;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_INLINE;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_INLINE_TOTAL;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_ITEMS;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.MAX_VARIANTS;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.HASH_SIZE;

public final class LanMeshProtocol {
    private static final int FORMAT = 0x4c4d4901;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_TEXT = 8192;

    public static final class Index {
        private final String actorId;
        private final long sequence;
        private final Set<WebDavModule> modules;
        private final Map<String, WebDavProtocolState.Entry> entries;
        private final Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes;

        public Index(String actorId, long sequence, Set<WebDavModule> modules,
                Map<String, WebDavProtocolState.Entry> entries,
                Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes) {
            this.actorId = actorId;
            this.sequence = sequence;
            this.modules = modules == null ? null : Collections.unmodifiableSet(new HashSet<>(modules));
            this.entries = entries == null ? null : Collections.unmodifiableMap(copyEntries(entries));
            this.historyDeletes = historyDeletes == null ? null : Collections.unmodifiableMap(copyHistory(historyDeletes));
        }

        public String actorId() { return actorId; }
        public long sequence() { return sequence; }
        public Set<WebDavModule> modules() { return modules == null ? null : Collections.unmodifiableSet(new HashSet<>(modules)); }
        public Map<String, WebDavProtocolState.Entry> entries() { return entries == null ? null : Collections.unmodifiableMap(copyEntries(entries)); }
        public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes() { return historyDeletes == null ? null : Collections.unmodifiableMap(copyHistory(historyDeletes)); }

        private static Map<String, WebDavProtocolState.Entry> copyEntries(Map<String, WebDavProtocolState.Entry> source) {
            Map<String, WebDavProtocolState.Entry> copy = new LinkedHashMap<>();
            for (Map.Entry<String, WebDavProtocolState.Entry> row : source.entrySet()) {
                WebDavProtocolState.Entry entry = row.getValue();
                if (entry == null || entry.versions == null) { copy.put(row.getKey(), entry); continue; }
                List<WebDavProtocolState.Version> versions = new ArrayList<>();
                for (WebDavProtocolState.Version version : entry.versions) versions.add(copyVersion(version));
                copy.put(row.getKey(), new WebDavProtocolState.Entry(entry.module, Collections.unmodifiableList(versions)));
            }
            return copy;
        }

        private static WebDavProtocolState.Version copyVersion(WebDavProtocolState.Version v) {
            if (v == null) return null;
            SortedMap<String, Long> clock = v.clock == null ? null : new TreeMap<>(v.clock);
            return new WebDavProtocolState.Version(v.id, clock, v.object, clone(v.hash), v.size, v.modifiedAt, v.file, clone(v.inline));
        }

        private static Map<String, WebDavJsonMaster.HistoryDeletion> copyHistory(Map<String, WebDavJsonMaster.HistoryDeletion> source) {
            Map<String, WebDavJsonMaster.HistoryDeletion> copy = new LinkedHashMap<>();
            for (Map.Entry<String, WebDavJsonMaster.HistoryDeletion> row : source.entrySet()) {
                WebDavJsonMaster.HistoryDeletion d = row.getValue();
                copy.put(row.getKey(), d == null ? null : new WebDavJsonMaster.HistoryDeletion(
                        d.id, d.sourceId, d.configType, d.scope, d.historyKey, d.siteKey, d.vodId, d.deletedAt));
            }
            return copy;
        }

        private static byte[] clone(byte[] value) { return value == null ? null : value.clone(); }
    }

    private LanMeshProtocol() { }

    public static byte[] encode(Index index) throws IOException {
        validate(index);
        BoundedBytes bytes = new BoundedBytes(MAX_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(FORMAT);
            out.writeUTF(index.actorId);
            out.writeLong(index.sequence);
            List<WebDavModule> modules = new ArrayList<>(index.modules);
            modules.sort(Comparator.comparingInt(Enum::ordinal));
            out.writeInt(modules.size());
            for (WebDavModule module : modules) out.writeUTF(module.id());
            TreeMap<String, WebDavProtocolState.Entry> entries = new TreeMap<>(index.entries);
            out.writeInt(entries.size());
            for (Map.Entry<String, WebDavProtocolState.Entry> row : entries.entrySet()) {
                WebDavProtocolState.writeKey(out, row.getKey());
                out.writeUTF(row.getValue().module.id());
                List<WebDavProtocolState.Version> versions = new ArrayList<>(row.getValue().versions);
                versions.sort(Comparator.comparing(v -> v.id));
                out.writeInt(versions.size());
                for (WebDavProtocolState.Version version : versions) {
                    WebDavProtocolState.Version portable = version.deleted() ? version
                            : new WebDavProtocolState.Version(version.id, version.clock, portableObjectId(row.getKey(), row.getValue().module, version),
                            version.hash, version.size, version.modifiedAt, version.file, version.inline);
                    WebDavProtocolState.writeVersion(out, portable);
                    out.writeByte(version.inline == null ? 0 : 1);
                    if (version.inline != null) {
                        out.writeInt(version.inline.length);
                        out.write(version.inline);
                    }
                }
            }
            TreeMap<String, WebDavJsonMaster.HistoryDeletion> deletes = new TreeMap<>(index.historyDeletes);
            out.writeInt(deletes.size());
            for (Map.Entry<String, WebDavJsonMaster.HistoryDeletion> row : deletes.entrySet()) {
                WebDavJsonMaster.HistoryDeletion event = row.getValue();
                out.writeUTF(event.id);
                out.writeUTF(event.sourceId);
                out.writeInt(event.configType);
                out.writeUTF(event.scope);
                out.writeUTF(event.historyKey);
                out.writeUTF(event.siteKey);
                out.writeUTF(event.vodId);
                out.writeLong(event.deletedAt);
            }
            out.flush();
            return bytes.toByteArray();
        } finally { bytes.clear(); }
    }

    public static Index decode(byte[] encoded) throws IOException {
        if (encoded == null || encoded.length > MAX_BYTES) throw invalid();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(encoded))) {
            if (in.readInt() != FORMAT) throw invalid();
            String actor = in.readUTF();
            long sequence = in.readLong();
            if (!WebDavProtocolState.isId(actor) || sequence < 0) throw invalid();
            int count = bounded(in.readInt(), WebDavModule.values().length);
            EnumSet<WebDavModule> modules = EnumSet.noneOf(WebDavModule.class);
            int priorOrdinal = -1;
            for (int i = 0; i < count; i++) {
                WebDavModule module = module(in.readUTF());
                if (module.ordinal() <= priorOrdinal || !modules.add(module)) throw invalid();
                priorOrdinal = module.ordinal();
            }
            count = bounded(in.readInt(), MAX_ITEMS);
            Map<String, WebDavProtocolState.Entry> entries = new TreeMap<>();
            Set<String> versionIds = new HashSet<>();
            String priorKey = null;
            long inlineTotal = 0;
            for (int i = 0; i < count; i++) {
                String key = WebDavProtocolState.readKey(in);
                if (priorKey != null && priorKey.compareTo(key) >= 0) throw invalid();
                priorKey = key;
                WebDavModule owner = module(in.readUTF());
                if (!WebDavModule.wireEnables(key, owner, modules)) throw invalid();
                int variants = bounded(in.readInt(), MAX_VARIANTS);
                if (variants == 0 || owner.recordLike() && variants != 1) throw invalid();
                List<WebDavProtocolState.Version> versions = new ArrayList<>(variants);
                String priorId = null;
                for (int j = 0; j < variants; j++) {
                    WebDavProtocolState.Version version = WebDavProtocolState.readVersion(in);
                    if (!version.deleted() && !version.object.equals(portableObjectId(key, owner, version))) throw invalid();
                    if (priorId != null && priorId.compareTo(version.id) >= 0) throw invalid();
                    priorId = version.id;
                    if (!versionIds.add(version.id) || version.modifiedAt < 0) throw invalid();
                    int storage = in.readUnsignedByte();
                    if (storage == 1) {
                        int size = bounded(in.readInt(), MAX_INLINE);
                        if (version.deleted() || version.file || size != version.size) throw invalid();
                        inlineTotal = boundedLong(inlineTotal, size, MAX_INLINE_TOTAL);
                        byte[] body = new byte[size];
                        in.readFully(body);
                        version = new WebDavProtocolState.Version(version.id, version.clock, version.object,
                                version.hash, version.size, version.modifiedAt, false, body);
                        validateInline(version);
                    } else if (storage != 0) throw invalid();
                    for (WebDavProtocolState.Version prior : versions) if (WebDavProtocolState.sameContent(prior, version)) throw invalid();
                    versions.add(version);
                }
                if (entries.put(key, new WebDavProtocolState.Entry(owner, versions)) != null) throw invalid();
            }
            count = bounded(in.readInt(), MAX_ITEMS);
            Map<String, WebDavJsonMaster.HistoryDeletion> history = new TreeMap<>();
            String priorDelete = null;
            for (int i = 0; i < count; i++) {
                String id = in.readUTF();
                String sourceId = in.readUTF();
                int configType = in.readInt();
                String scope = in.readUTF();
                String historyKey = in.readUTF();
                String siteKey = in.readUTF();
                String vodId = in.readUTF();
                long deletedAt = in.readLong();
                WebDavJsonMaster.HistoryDeletion event = new WebDavJsonMaster.HistoryDeletion(
                        id, sourceId, configType, scope, historyKey, siteKey, vodId, deletedAt);
                validateHistory(id, event);
                if (priorDelete != null && priorDelete.compareTo(id) >= 0 || history.put(id, event) != null) throw invalid();
                priorDelete = id;
            }
            if (in.read() != -1) throw invalid();
            Index result = new Index(actor, sequence, modules, entries, history);
            validate(result);
            return result;
        } catch (IOException error) {
            throw error;
        } catch (RuntimeException malformed) {
            throw invalid();
        }
    }

    public static String digest(Index index) throws IOException {
        MessageDigest digest = sha256();
        for (Map.Entry<String, String> row : moduleDigests(index).entrySet()) {
            updateString(digest, row.getKey());
            updateString(digest, row.getValue());
        }
        return hex(digest.digest());
    }

    public static Map<String, String> moduleDigests(Index index) throws IOException {
        validate(index);
        Map<String, String> result = new LinkedHashMap<>();
        for (WebDavModule module : WebDavModule.values()) {
            if (!index.modules.contains(module)) continue;
            MessageDigest digest = sha256();
            updateString(digest, module.id());
            TreeMap<String, WebDavProtocolState.Entry> entries = new TreeMap<>(index.entries);
            for (Map.Entry<String, WebDavProtocolState.Entry> row : entries.entrySet()) {
                if (!WebDavModule.enables(row.getKey(), row.getValue().module, Collections.singleton(module))) continue;
                updateString(digest, row.getKey());
                List<WebDavProtocolState.Version> versions = new ArrayList<>(row.getValue().versions);
                versions.sort(Comparator.comparing(v -> v.id));
                updateInt(digest, versions.size());
                for (WebDavProtocolState.Version version : versions) updateOperation(digest, version);
            }
            if (module == WebDavModule.HISTORY) {
                TreeMap<String, WebDavJsonMaster.HistoryDeletion> deletes = new TreeMap<>(index.historyDeletes);
                for (WebDavJsonMaster.HistoryDeletion event : deletes.values()) updateHistory(digest, event);
            }
            result.put(module.id(), hex(digest.digest()));
        }
        return Collections.unmodifiableMap(result);
    }

    private static void validate(Index index) throws IOException {
        if (index == null || !WebDavProtocolState.isId(index.actorId) || index.sequence < 0 || index.modules == null
                || index.modules.size() > WebDavModule.values().length || index.entries == null || index.historyDeletes == null) throw invalid();
        for (WebDavModule module : index.modules) if (module == null) throw invalid();
        bounded(index.entries.size(), MAX_ITEMS);
        Set<String> ids = new HashSet<>();
        long inlineTotal = 0;
        for (Map.Entry<String, WebDavProtocolState.Entry> row : index.entries.entrySet()) {
            String key = row.getKey();
            WebDavProtocolState.Entry entry = row.getValue();
            if (!WebDavProtocolState.validKey(key) || entry == null || entry.module == null
                    || !WebDavModule.wireEnables(key, entry.module, index.modules)
                    || !WebDavModule.canonical(key, entry.module) || entry.versions == null || entry.versions.isEmpty()
                    || entry.versions.size() > MAX_VARIANTS || entry.module.recordLike() && entry.versions.size() != 1) throw invalid();
            for (WebDavProtocolState.Version version : entry.versions) {
                if (version == null || !WebDavProtocolState.isId(version.id) || !ids.add(version.id) || version.modifiedAt < 0
                        || version.clock == null || version.clock.isEmpty() || version.clock.size() > MAX_ACTORS) throw invalid();
                for (Map.Entry<String, Long> clock : version.clock.entrySet())
                    if (!WebDavProtocolState.isId(clock.getKey()) || clock.getValue() == null || clock.getValue() <= 0) throw invalid();
                if (version.deleted()) {
                    if (version.hash != null || version.size != 0 || version.file || version.inline != null) throw invalid();
                } else {
                    long max = version.file ? MAX_FILE : MAX_DATA;
                    if (!WebDavProtocolState.isId(version.object) || version.hash == null || version.hash.length != HASH_SIZE
                            || version.size < 0 || version.size > max || version.inline != null && (version.file
                            || version.size != version.inline.length || version.inline.length > MAX_INLINE)) throw invalid();
                    if (version.inline != null) {
                        inlineTotal = boundedLong(inlineTotal, version.inline.length, MAX_INLINE_TOTAL);
                        validateInline(version);
                    }
                }
            }
        }
        if (!index.historyDeletes.isEmpty() && !index.modules.contains(WebDavModule.HISTORY)) throw invalid();
        bounded(index.historyDeletes.size(), MAX_ITEMS);
        for (Map.Entry<String, WebDavJsonMaster.HistoryDeletion> row : index.historyDeletes.entrySet())
            validateHistory(row.getKey(), row.getValue());
    }

    private static void validateHistory(String id, WebDavJsonMaster.HistoryDeletion event) throws IOException {
        if (event == null || !WebDavProtocolState.isId(id) || !id.equals(event.id) || !WebDavProtocolState.isId(event.sourceId)
                || event.deletedAt <= 0 || !("all".equals(event.scope) || "site".equals(event.scope) || "item".equals(event.scope))
                || event.historyKey == null || event.siteKey == null || event.vodId == null
                || event.historyKey.length() > MAX_TEXT || event.siteKey.length() > MAX_TEXT || event.vodId.length() > MAX_TEXT) throw invalid();
    }

    private static void validateInline(WebDavProtocolState.Version version) throws IOException {
        if (version.deleted() || version.file || version.inline == null || version.inline.length != version.size
                || !MessageDigest.isEqual(version.hash, sha256().digest(version.inline))) throw invalid();
    }

    static String portableObjectId(String key, WebDavModule module, WebDavProtocolState.Version version) throws IOException {
        if (version == null || version.deleted() || version.hash == null || version.hash.length != HASH_SIZE) throw invalid();
        MessageDigest digest = sha256();
        updateString(digest, "webhtv-lan-mesh-object-v1");
        updateString(digest, module.id());
        updateString(digest, key);
        updateString(digest, version.id);
        digest.update(version.hash);
        byte[] bytes = digest.digest();
        long most = 0, least = 0;
        for (int i = 0; i < 8; i++) most = (most << 8) | (bytes[i] & 255L);
        for (int i = 8; i < 16; i++) least = (least << 8) | (bytes[i] & 255L);
        most = (most & 0xffffffffffff0fffL) | 0x0000000000005000L;
        least = (least & 0x3fffffffffffffffL) | 0x8000000000000000L;
        return new UUID(most, least).toString();
    }

    private static WebDavModule module(String id) throws IOException {
        for (WebDavModule module : WebDavModule.values()) if (module.id().equals(id)) return module;
        throw invalid();
    }

    private static int bounded(int value, int max) throws IOException {
        if (value < 0 || value > max) throw invalid();
        return value;
    }

    private static long boundedLong(long total, long addition, long max) throws IOException {
        if (addition < 0 || total > max - addition) throw invalid();
        return total + addition;
    }

    private static IOException invalid() { return WebDavProtocolState.invalid(); }

    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IOException(impossible); }
    }

    private static void updateOperation(MessageDigest digest, WebDavProtocolState.Version version) {
        updateString(digest, version.id);
        updateInt(digest, version.clock.size());
        for (Map.Entry<String, Long> part : version.clock.entrySet()) {
            updateString(digest, part.getKey());
            updateLong(digest, part.getValue());
        }
        updateLong(digest, version.modifiedAt);
        digest.update((byte) (version.deleted() ? 0 : version.file ? 2 : 1));
        if (!version.deleted()) {
            updateLong(digest, version.size);
            digest.update(version.hash);
        }
    }

    private static void updateHistory(MessageDigest digest, WebDavJsonMaster.HistoryDeletion event) {
        updateString(digest, event.id);
        updateString(digest, event.sourceId);
        updateInt(digest, event.configType);
        updateString(digest, event.scope);
        updateString(digest, event.historyKey);
        updateString(digest, event.siteKey);
        updateString(digest, event.vodId);
        updateLong(digest, event.deletedAt);
    }

    private static void updateString(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        updateInt(digest, bytes.length);
        digest.update(bytes);
    }

    private static void updateInt(MessageDigest digest, int value) {
        digest.update((byte) (value >>> 24)); digest.update((byte) (value >>> 16));
        digest.update((byte) (value >>> 8)); digest.update((byte) value);
    }

    private static void updateLong(MessageDigest digest, long value) {
        updateInt(digest, (int) (value >>> 32)); updateInt(digest, (int) value);
    }

    private static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 255;
            chars[i * 2] = digits[value >>> 4]; chars[i * 2 + 1] = digits[value & 15];
        }
        return new String(chars);
    }

    private static final class BoundedBytes extends OutputStream {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final int max;
        BoundedBytes(int max) { this.max = max; }
        @Override public void write(int value) throws IOException {
            if (out.size() >= max) throw invalid();
            out.write(value);
        }
        @Override public void write(byte[] value, int offset, int length) throws IOException {
            if (length < 0 || length > max - out.size()) throw invalid();
            out.write(value, offset, length);
        }
        byte[] toByteArray() { return out.toByteArray(); }
        void clear() { byte[] bytes = out.toByteArray(); Arrays.fill(bytes, (byte) 0); out.reset(); }
    }
}
