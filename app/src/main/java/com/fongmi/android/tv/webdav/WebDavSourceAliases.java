package com.fongmi.android.tv.webdav;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.fongmi.android.tv.webdav.WebDavDataCodec.*;

final class WebDavSourceAliases {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private final File path;
    private String generation = "";
    private Map<String, JsonObject> entries = new LinkedHashMap<>();
    private boolean loaded;

    WebDavSourceAliases(File directory) { path = directory == null ? null : new File(directory, "source-aliases-v1.json"); }

    void load(String current) {
        if (!loaded) {
            if (path != null && path.exists()) {
                try (InputStream in = new FileInputStream(path)) {
                    if (path.length() > MAX_BYTES) throw new IOException("Source mapping exceeds limit");
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192]; int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (bytes.size() + n > MAX_BYTES) throw new IOException("Source mapping exceeds limit");
                        bytes.write(buffer, 0, n);
                    }
                    JsonObject root = JsonParser.parseString(bytes.toString(StandardCharsets.UTF_8.name())).getAsJsonObject();
                    if (integer(root, "version") != 1) throw new IOException("Invalid source mapping");
                    generation = text(root, "generation");
                    for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("entries").entrySet()) {
                        JsonObject value = e.getValue().getAsJsonObject();
                        if (!value.has("source") || !value.has("localKey") || !value.has("localSourceId")) throw new IOException("Invalid source mapping");
                        entries.put(e.getKey(), value.deepCopy());
                    }
                    for (JsonObject value : entries.values()) if (entries.containsKey(text(value, "localKey"))) throw new IOException("Invalid chained source mapping");
                } catch (Exception e) { throw new IllegalStateException("Cannot read source mapping", e); }
            }
            loaded = true;
        }
        if (!Objects.equals(generation, current)) { generation = current; entries.clear(); }
    }

    Map<String, JsonObject> copy() {
        Map<String, JsonObject> copy = new LinkedHashMap<>();
        for (Map.Entry<String, JsonObject> e : entries.entrySet()) copy.put(e.getKey(), e.getValue().deepCopy());
        return copy;
    }

    void save(Map<String, JsonObject> changed) throws IOException {
        if (generation.isEmpty()) throw new IOException("Database identity unavailable");
        JsonObject root = new JsonObject(), values = new JsonObject();
        root.addProperty("version", 1); root.addProperty("generation", generation);
        for (Map.Entry<String, JsonObject> e : changed.entrySet()) values.add(e.getKey(), e.getValue());
        root.add("entries", values);
        byte[] data = bytes(root);
        if (data.length > MAX_BYTES) throw new IOException("Source mapping exceeds limit");
        if (path != null) {
            File directory = path.getParentFile();
            if (!directory.exists() && !directory.mkdirs()) throw new IOException("Cannot create source mapping directory");
            File temporary = new File(directory, path.getName() + ".new");
            try {
                try (FileOutputStream out = new FileOutputStream(temporary)) { out.write(data); out.getFD().sync(); }
                if (!temporary.renameTo(path)) throw new IOException("Cannot replace source mapping");
            } finally { if (temporary.exists()) temporary.delete(); }
        }
        entries = changed;
    }

    JsonObject get(String key) { return entries.get(key); }
    String localKey(String key) { JsonObject entry = entries.get(key); return entry == null ? key : text(entry, "localKey"); }

    void retire(String key) throws IOException {
        Map<String, JsonObject> changed = copy();
        changed.get(key).addProperty("retired", true);
        save(changed);
    }

    WebDavItem project(String remoteKey, WebDavItem local) {
        JsonObject alias = get(remoteKey);
        if (alias == null || local == null) return null;
        if (alias.has("retired") && alias.get("retired").getAsBoolean()) return null;
        JsonObject payload = JsonParser.parseString(new String(local.data, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject localSource = payload.getAsJsonObject("source");
        if (text(payload, "kind").equals("Config")) {
            JsonObject row = payload.getAsJsonObject("row"), remote = alias.getAsJsonObject("source");
            if (!text(row, "syncIdentity").equals(text(alias, "localSourceId"))) return null;
            row.add("syncIdentity", remote.get("syncIdentity"));
            return new WebDavItem(remoteKey, local.module, bytes(payload), local.modifiedAt, local.binding);
        }
        if (localSource == null || !text(localSource, "syncIdentity").equals(text(alias, "localSourceId"))) return null;
        payload.add("source", alias.getAsJsonObject("source").deepCopy());
        if (!identity(text(payload, "kind"), payload.getAsJsonObject("row"), payload.getAsJsonObject("source")).equals(remoteKey)) return null;
        return new WebDavItem(remoteKey, local.module, bytes(payload), local.modifiedAt, local.binding);
    }

    void project(Map<String, WebDavItem> items, Set<String> partial) {
        Map<String, WebDavItem> base = new LinkedHashMap<>(items);
        for (Map.Entry<String, JsonObject> e : entries.entrySet()) {
            String localKey = text(e.getValue(), "localKey");
            WebDavItem projected = project(e.getKey(), base.get(localKey));
            if (projected == null) continue;
            WebDavItem existing = items.putIfAbsent(projected.key, projected);
            if (existing != null && !Arrays.equals(existing.data, projected.data)) throw new IllegalStateException("Ambiguous source projection");
            if (partial.contains(localKey)) partial.add(projected.key);
        }
    }

    boolean sameSource(String actual, String event, int type) {
        if (actual.equals(event)) return true;
        if (actual.isEmpty() || event.isEmpty()) return false;
        for (JsonObject alias : entries.values()) {
            JsonObject remote = alias.getAsJsonObject("source");
            if (integer(remote, "type") != type) continue;
            String local = text(alias, "localSourceId"), foreign = text(remote, "syncIdentity");
            if (actual.equals(local) && event.equals(foreign) || actual.equals(foreign) && event.equals(local)) return true;
        }
        return false;
    }
}
