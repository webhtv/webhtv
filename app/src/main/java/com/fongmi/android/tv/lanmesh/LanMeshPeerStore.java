package com.fongmi.android.tv.lanmesh;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LanMeshPeerStore {
    private static final int MAX_PEERS = 64;
    private static final int MAX_FILE_BYTES = 64 * 1024;
    private static final Gson GSON = new Gson();

    public static final class Peer {
        public final String id; // actorId or manual host:port before handshake
        public final String actorId;
        public final String name;
        public final String host;
        public final int port;
        public final long lastSeenAt;
        public final long lastSyncedAt;
        public final boolean manual;
        public final boolean online;

        public Peer(String id, String actorId, String name, String host, int port, long lastSeenAt, long lastSyncedAt, boolean manual, boolean online) {
            this.id = id;
            this.actorId = actorId == null ? "" : actorId;
            this.name = name == null || name.trim().isEmpty() ? host + ":" + port : name.trim();
            this.host = host;
            this.port = port;
            this.lastSeenAt = lastSeenAt;
            this.lastSyncedAt = lastSyncedAt;
            this.manual = manual;
            this.online = online;
        }

        public String baseUrl() {
            String escaped = host.replace("%", "%25");
            String h = escaped.contains(":") && !escaped.startsWith("[") ? "[" + escaped + "]" : escaped;
            return "http://" + h + ":" + port;
        }

        public Peer withOnline(boolean isOnline, long seenAt) {
            return new Peer(id, actorId, name, host, port, seenAt > 0 ? seenAt : lastSeenAt, lastSyncedAt, manual, isOnline);
        }

        public Peer withSynced(String confirmedActor, String confirmedName, long syncedAt) {
            String resolvedActor = confirmedActor != null && !confirmedActor.isEmpty() ? confirmedActor : actorId;
            String resolvedId = !resolvedActor.isEmpty() ? resolvedActor : id;
            String resolvedName = confirmedName != null && !confirmedName.trim().isEmpty() ? confirmedName.trim() : name;
            return new Peer(resolvedId, resolvedActor, resolvedName, host, port, Math.max(lastSeenAt, syncedAt), syncedAt, manual, true);
        }
    }

    private final File file;
    private final Map<String, Peer> peers = new LinkedHashMap<>();

    public LanMeshPeerStore(File file) {
        if (file == null) throw new IllegalArgumentException("Peer cache file is required");
        try {
            this.file = file.getCanonicalFile();
            if (this.file.getParentFile() == null) throw new IOException("Invalid peer cache target");
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid peer cache file", e);
        }
        loadQuietly();
    }

    public synchronized List<Peer> all() {
        List<Peer> list = new ArrayList<>(peers.values());
        list.sort(Comparator.comparing((Peer p) -> !p.online).thenComparingLong(p -> -p.lastSeenAt));
        return list;
    }

    public synchronized Peer upsert(Peer incoming) {
        Peer valid = validated(incoming);
        if (valid == null) return null;
        Map<String, Peer> next = new LinkedHashMap<>(peers);
        Peer merged = merge(next, valid);
        trim(next);
        persist(next);
        peers.clear();
        peers.putAll(next);
        return merged;
    }

    public synchronized Peer addManual(String host, int port, String name) {
        String normalized = normalizeHost(host);
        if (normalized == null || port <= 0 || port > 65535) return null;
        return upsert(new Peer(endpointKey(normalized, port), "", name, normalized, port, System.currentTimeMillis(), 0L, true, false));
    }

    public synchronized void markOffline(String id) {
        Peer p = peers.get(id);
        if (p != null && p.online) peers.put(id, p.withOnline(false, p.lastSeenAt));
    }

    public synchronized void remove(String id) {
        if (!peers.containsKey(id)) return;
        Map<String, Peer> next = new LinkedHashMap<>(peers);
        next.remove(id);
        persist(next);
        peers.clear();
        peers.putAll(next);
    }

    public synchronized void clear() {
        persist(new LinkedHashMap<>());
        peers.clear();
    }

    public static String endpointKey(String host, int port) {
        String normalized = normalizeHost(host);
        return normalized == null ? "" : "endpoint:" + normalized + ":" + port;
    }

    static String normalizeHost(String value) {
        if (value == null) return null;
        String host = value.trim();
        if (host.isEmpty() || host.length() > 96) return null;
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        if (host.indexOf(':') < 0) {
            String[] octets = host.split("\\.", -1);
            if (octets.length != 4) return null;
            for (String octet : octets) {
                if (!octet.matches("[0-9]{1,3}") || octet.length() > 1 && octet.charAt(0) == '0' || Integer.parseInt(octet) > 255) return null;
            }
            return LanMeshCrypto.isPrivateLanAddress(host) ? host : null;
        }
        int percent = host.indexOf('%');
        String zone = percent < 0 ? "" : host.substring(percent + 1);
        String literal = percent < 0 ? host : host.substring(0, percent);
        if (!literal.matches("[0-9a-fA-F:.]+") || percent >= 0 && !zone.matches("[A-Za-z0-9_-]{1,16}")) return null;
        try {
            InetAddress address = InetAddress.getByName(literal);
            if (!(address instanceof Inet6Address) || !LanMeshCrypto.isPrivateLanAddress(literal)) return null;
            if (percent >= 0 && !address.isLinkLocalAddress()) return null;
            return address.getHostAddress() + (zone.isEmpty() ? "" : "%" + zone);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Peer validated(Peer peer) {
        if (peer == null || !safeText(peer.id, 128, false) || !safeText(peer.actorId, 128, true)
                || !safeText(peer.name, 128, false) || peer.port <= 0 || peer.port > 65535
                || peer.lastSeenAt < 0 || peer.lastSyncedAt < 0) return null;
        String host = normalizeHost(peer.host);
        if (host == null) return null;
        String id = peer.actorId.isEmpty() ? peer.manual ? endpointKey(host, peer.port) : peer.id : peer.actorId;
        return new Peer(id, peer.actorId, peer.name, host, peer.port, peer.lastSeenAt, peer.lastSyncedAt, peer.manual, peer.online);
    }

    private static boolean safeText(String text, int limit, boolean empty) {
        if (text == null || text.length() > limit || !empty && text.isEmpty()) return false;
        for (int i = 0; i < text.length(); i++) if (Character.isISOControl(text.charAt(i))) return false;
        return true;
    }

    private static Peer merge(Map<String, Peer> target, Peer incoming) {
        String actor = incoming.actorId;
        long seen = incoming.lastSeenAt, synced = incoming.lastSyncedAt;
        boolean manual = incoming.manual;
        List<String> duplicateKeys = new ArrayList<>();
        for (Peer old : target.values()) {
            if (old.id.equals(incoming.id) || !actor.isEmpty() && actor.equals(old.actorId)
                    || old.port == incoming.port && old.host.equals(incoming.host)) {
                duplicateKeys.add(old.id);
                if (actor.isEmpty()) actor = old.actorId;
                seen = Math.max(seen, old.lastSeenAt);
                synced = Math.max(synced, old.lastSyncedAt);
                manual |= old.manual;
            }
        }
        for (String key : duplicateKeys) target.remove(key);
        String id = actor.isEmpty() ? incoming.id : actor;
        Peer merged = new Peer(id, actor, incoming.name, incoming.host, incoming.port, seen, synced, manual, incoming.online);
        target.put(id, merged);
        return merged;
    }

    private static void trim(Map<String, Peer> target) {
        while (target.size() > MAX_PEERS) {
            Peer oldest = null;
            for (Peer peer : target.values()) {
                if (oldest == null || oldest.manual && !peer.manual || oldest.manual == peer.manual && peer.lastSeenAt < oldest.lastSeenAt) oldest = peer;
            }
            target.remove(oldest.id);
        }
    }

    private void loadQuietly() {
        if (!file.isFile()) return;
        try {
            if (file.length() > MAX_FILE_BYTES) return;
            byte[] bytes = new byte[MAX_FILE_BYTES + 1];
            int size = 0;
            try (FileInputStream in = new FileInputStream(file)) {
                while (size < bytes.length) {
                    int count = in.read(bytes, size, bytes.length - size);
                    if (count < 0) break;
                    size += count;
                }
            }
            if (size > MAX_FILE_BYTES) return;
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, 0, size)).toString();
            Map<String, Peer> restored = new LinkedHashMap<>();
            try (JsonReader reader = new JsonReader(new StringReader(text))) {
                reader.beginArray();
                int count = 0;
                while (reader.hasNext()) {
                    if (++count > MAX_PEERS) throw new IOException("Too many peers");
                    Peer peer = readPeer(reader);
                    if (peer == null) throw new IOException("Invalid peer");
                    merge(restored, peer);
                }
                reader.endArray();
                if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing peer data");
            }
            peers.putAll(restored);
        } catch (Exception ignored) {}
    }

    private static Peer readPeer(JsonReader reader) throws IOException {
        String id = null, actor = "", name = "", host = null;
        int port = 0;
        long seen = 0, synced = 0;
        boolean manual = false;
        Set<String> fields = new HashSet<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String field = reader.nextName();
            if (!fields.add(field)) throw new IOException("Duplicate peer field");
            switch (field) {
                case "id": id = readText(reader); break;
                case "actorId": actor = readText(reader); break;
                case "name": name = readText(reader); break;
                case "host": host = readText(reader); break;
                case "port": port = Math.toIntExact(readNumber(reader)); break;
                case "lastSeenAt": seen = readNumber(reader); break;
                case "lastSyncedAt": synced = readNumber(reader); break;
                case "manual": manual = reader.nextBoolean(); break;
                case "online": reader.nextBoolean(); break;
                default: throw new IOException("Unknown peer field");
            }
        }
        reader.endObject();
        return validated(new Peer(id, actor, name, host, port, seen, synced, manual, false));
    }

    private static String readText(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new IOException("Invalid peer text");
        return reader.nextString();
    }

    private static long readNumber(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.NUMBER) throw new IOException("Invalid peer number");
        return Long.parseLong(reader.nextString());
    }

    private void persist(Map<String, Peer> next) {
        File tmp = null;
        try {
            File parent = file.getParentFile();
            if (!file.equals(file.getCanonicalFile()) || file.exists() && !file.isFile()) throw new IOException("Invalid cache target");
            if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create cache directory");
            JsonArray arr = new JsonArray();
            for (Peer p : next.values()) {
                JsonObject o = new JsonObject();
                o.addProperty("id", p.id);
                o.addProperty("actorId", p.actorId);
                o.addProperty("name", p.name);
                o.addProperty("host", p.host);
                o.addProperty("port", p.port);
                o.addProperty("lastSeenAt", p.lastSeenAt);
                o.addProperty("lastSyncedAt", p.lastSyncedAt);
                o.addProperty("manual", p.manual);
                arr.add(o);
            }
            byte[] encoded = GSON.toJson(arr).getBytes(StandardCharsets.UTF_8);
            if (encoded.length > MAX_FILE_BYTES) throw new IOException("Peer cache is too large");
            tmp = File.createTempFile("mesh-peers-", ".tmp", parent);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(encoded);
                out.getFD().sync();
            }
            if (!com.fongmi.android.tv.webdav.SyncCoordinator.replaceFile(tmp, file)) throw new IOException("Cannot replace peer cache");
        } catch (Exception error) {
            throw new IllegalStateException("Unable to persist peer cache", error);
        } finally {
            if (tmp != null && tmp.exists() && tmp.getParentFile().equals(file.getParentFile()) && !tmp.delete())
                throw new IllegalStateException("Unable to clean peer cache temporary file");
        }
    }
}
